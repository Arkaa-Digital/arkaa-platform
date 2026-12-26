package com.arkaa.organisation.application;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.organisation.application.Organisation.Facility;
import com.arkaa.organisation.application.Organisation.FacilityInput;
import com.arkaa.organisation.application.Organisation.Profile;
import com.arkaa.organisation.application.Organisation.ProfileInput;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.persistence.PersistenceContext;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Transactional(readOnly = true)
public class OrganisationAdministration {
  private static final Set<String> TYPES =
      Set.of("HOSPITAL", "CLINIC", "DAY_CARE", "LAB", "PHARMACY", "DIAGNOSTIC");
  static final String FACILITY_LABELS = "facility-labels-v1";
  private static final int SEARCH_PAGE = 201;
  private final Organisation records;
  private final EventPublisher events;
  private final Clock clock;
  private final UuidV7 ids;
  private final ExportGate exports;
  private final TransactionOperations transactions;
  private final TransactionOperations readOnly;

  /** Confirms an export id for a user, tenant and entity type (CORE-049); false refuses. */
  @FunctionalInterface
  public interface ExportGate {
    boolean permits(UUID tenant, UUID facility, UUID exportId, UUID userId, String entityType);
  }

  /** Without an export check every export id is refused. */
  OrganisationAdministration(Organisation records, EventPublisher events, Clock clock) {
    this(records, events, clock, (tenant, facility, exportId, userId, entityType) -> false);
  }

  OrganisationAdministration(
      Organisation records, EventPublisher events, Clock clock, ExportGate exports) {
    this(records, events, clock, exports, TransactionOperations.withoutTransaction());
  }

  @Autowired
  OrganisationAdministration(
      Organisation records,
      EventPublisher events,
      Clock clock,
      ExportGate exports,
      TransactionOperations transactions) {
    this.records = records;
    this.events = events;
    this.clock = clock;
    this.ids = new UuidV7(clock);
    this.exports = exports;
    this.transactions = transactions;
    this.readOnly = readOnly(transactions);
  }

  /** The plain list reads only; with a transaction template it runs in a read-only transaction. */
  static TransactionOperations readOnly(TransactionOperations transactions) {
    if (transactions instanceof TransactionTemplate template
        && template.getTransactionManager() != null) {
      var copy = new TransactionTemplate(template.getTransactionManager(), template);
      copy.setReadOnly(true);
      return copy;
    }
    return transactions;
  }

  public Optional<Profile> profile() {
    return records.profile();
  }

  @Transactional
  public Optional<Profile> updateProfile(ProfileInput input, long version) {
    if (!valid(input.legalName(), 200)
        || !valid(input.displayName(), 120)
        || input.primaryContact() == null) {
      throw new Invalid("INVALID-PROFILE", "Profile fields are invalid");
    }
    var result = records.updateProfile(input, version);
    if (result.isEmpty() && records.profile().isPresent()) {
      throw new Organisation.Conflict("Profile version changed");
    }
    return result;
  }

  public Optional<Facility> facility(UUID id) {
    return records.facility(id);
  }

  public List<Facility> search(String term, String cursor) {
    if (term.length() > 200 || !cursor.matches("[A-Z0-9_-]{0,20}")) {
      throw new Invalid("INVALID-SEARCH", "Search or cursor is invalid");
    }
    return records.search(term, cursor);
  }

  /**
   * CORE-049: with an export id the page is read only after the export check passes (refused
   * otherwise, nothing read), and the ids of the facilities returned are recorded under the export
   * id and facility; without one the list behaves as before. The check calls the audit service
   * before any transaction opens, so a slow check holds no database connection.
   */
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  public List<Facility> search(String term, String cursor, UUID exportId, UUID facility) {
    if (exportId == null) {
      return readOnly.execute(status -> search(term, cursor));
    }
    if (term.length() > 200 || !cursor.matches("[A-Z0-9_-]{0,20}")) {
      throw new Invalid("INVALID-SEARCH", "Search or cursor is invalid");
    }
    var scope = PersistenceContext.require();
    if (!exports.permits(
        scope.tenant().tenantId(), facility, exportId, scope.actorId(), "FACILITY")) {
      throw new AccessDeniedException("Export not confirmed");
    }
    return transactions.execute(status -> {
      var rows = records.search(term, cursor);
      records.auditExport(
          exportId,
          facility,
          "FACILITY",
          rows.stream().limit(SEARCH_PAGE - 1).map(Facility::id).toList());
      return rows;
    });
  }

  @Transactional
  public Facility create(FacilityInput input, String key, String trace) {
    validate(input);
    if (!valid(key, 128)) throw new Invalid("INVALID-REQUEST-KEY", "Request key is invalid");
    var id = ids.generate();
    var result = records.create(id, input, key);
    if (id.equals(result.id())) publish(result, "organisation.facility.created.v1", trace);
    return result;
  }

  @Transactional
  public Optional<Facility> update(UUID id, FacilityInput input, long version, String trace) {
    validate(input);
    var original = records.facility(id);
    if (original.isEmpty()) return Optional.empty();
    var record = original.get();
    if (!"ACTIVE".equals(record.status())) {
      throw new Organisation.Conflict("Inactive facilities are read-only");
    }
    if (!record.fields().code().equals(input.code())) {
      throw new Organisation.Conflict("Facility code is immutable");
    }
    var result =
        records
            .update(id, input, version)
            .orElseThrow(() -> new Organisation.Conflict("Facility version changed"));
    publish(result, "organisation.facility.updated.v1", trace);
    return Optional.of(result);
  }

  @Transactional
  public Optional<Facility> deactivate(UUID id, LocalDate date, String trace) {
    if (date == null) throw new Invalid("INVALID-DATE", "An effective date is required");
    var current = records.facility(id);
    if (current.isEmpty()) return Optional.empty();
    var facility = current.get();
    var today = clock.instant().atZone(ZoneId.of(facility.fields().timezone())).toLocalDate();
    if (date.isAfter(today)) {
      throw new Organisation.Conflict("Facility cannot be deactivated on a future date");
    }
    var result = records.deactivate(id, date);
    if (result.isPresent() && result.get().changed()) {
      publish(result.get().facility(), "organisation.facility.deactivated.v1", trace);
    }
    return result.map(Organisation.DeactivationResult::facility);
  }

  /**
   * Republishes every facility of the bound tenant once as organisation.facility.updated.v1 with
   * its current code, name and state, so consumers that missed earlier events (facilities
   * deactivated before CORE-043) catch up. Returns the number of events, 0 when already done.
   */
  @Transactional
  public int republishFacilityLabels() {
    if (!records.claimBackfill(FACILITY_LABELS)) return 0;
    var count = 0;
    var cursor = "";
    while (true) {
      var page = records.search("", cursor);
      for (var facility : page) {
        publish(facility, "organisation.facility.updated.v1", null);
        count++;
      }
      if (page.size() < SEARCH_PAGE) return count;
      cursor = page.getLast().fields().code();
    }
  }

  /** Facility events carry the facility code, name and state only; no personal data. */
  private void publish(Facility facility, String type, String trace) {
    var id = facility.id();
    var scope = PersistenceContext.require();
    String traceId =
        trace != null && trace.matches("00-(?!0{32}-)[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}")
            ? trace.substring(3, 35)
            : ids.generate().toString().replace("-", "");
    events.publish(
        new EventEnvelope(
            ids.generate(),
            URI.create("/organisation"),
            type,
            clock.instant(),
            scope.tenant().tenantId(),
            id,
            scope.actorId(),
            traceId,
            id.toString(),
            Map.of(
                "facilityId",
                id,
                "code",
                facility.fields().code(),
                "name",
                facility.fields().name(),
                "active",
                "ACTIVE".equals(facility.status()) && !type.endsWith(".deactivated.v1"))));
  }

  private static void validate(FacilityInput input) {
    if (input.code() == null
        || !input.code().matches("[A-Z0-9_-]{1,20}")
        || !valid(input.name(), 200)
        || input.type() == null
        || !TYPES.contains(input.type())
        || input.address() == null
        || !valid(input.stateCode(), 5)
        || !valid(input.timezone(), 40)
        || !ZoneId.getAvailableZoneIds().contains(input.timezone())
        || (input.gstin() != null && !input.gstin().matches("[0-9A-Z]{15}"))) {
      throw new Invalid("INVALID-FACILITY", "Facility fields are invalid");
    }
  }

  private static boolean valid(String text, int maxLength) {
    return text != null && !text.isBlank() && text.length() <= maxLength;
  }

  public static final class Invalid extends RuntimeException {
    private final String code;

    Invalid(String code, String detail) {
      super(detail);
      this.code = code;
    }

    public String code() {
      return code;
    }
  }
}
