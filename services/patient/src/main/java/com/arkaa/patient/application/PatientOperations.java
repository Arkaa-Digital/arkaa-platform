package com.arkaa.patient.application;

import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.Directory.Row;
import com.arkaa.patient.domain.PatientImportPolicy;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

public class PatientOperations {
  private final Directory records;
  private final Clock clock;
  private final UUID importer;
  private final ExportGate exports;

  /** Confirms an export id for a user, tenant and entity type (CORE-049); false refuses. */
  @FunctionalInterface
  public interface ExportGate {
    boolean permits(UUID tenant, UUID facility, UUID exportId, UUID userId, String entityType);
  }

  /** Without an export check every export id is refused. */
  public PatientOperations(Directory records, Clock clock, UUID importer) {
    this(records, clock, importer, (tenant, facility, exportId, userId, entityType) -> false);
  }

  public PatientOperations(Directory records, Clock clock, UUID importer, ExportGate exports) {
    this.records = records;
    this.clock = clock;
    this.importer = importer;
    this.exports = exports;
  }

  private static Context context(RequestDataScope user, UUID key, String action) {
    Scope scope = user.permissions().get("PAT.PATIENT." + action);
    if (scope != Scope.FACILITY && scope != Scope.TENANT)
      throw new AccessDeniedException("Facility access required");
    return new Context(user.tenant().tenantId(), user.facility().facilityId(), user.actorId(), key);
  }

  @Transactional
  public Directory.Page page(
      RequestDataScope user, UUID key, Directory.Filter filter, boolean export) {
    return page(user, key, filter, export, null);
  }

  /**
   * CORE-049: with an export id the page is served only after the export check passes, and the ids
   * returned are recorded under the export id; without one the list behaves as before.
   */
  @Transactional
  public Directory.Page page(
      RequestDataScope user, UUID key, Directory.Filter filter, boolean export, UUID exportId) {
    var c = context(user, key, "READ");
    if (export) context(user, key, "EXPORT");
    if (exportId != null
        && !exports.permits(c.tenant(), c.facility(), exportId, c.actor(), "PATIENT"))
      throw new AccessDeniedException("Export not confirmed");
    var page = Directory.Page.of(records.search(c, filter), filter.limit());
    var returned = page.items().stream().map(Row::id).toList();
    if (exportId != null) records.auditExport(c, exportId, returned);
    else records.audit(c, export ? "EXPORT" : "LIST", returned);
    return page;
  }

  @Transactional
  public List<Directory.Result> duplicates(
      RequestDataScope user, UUID key, Directory.Duplicate input) {
    var c = context(user, key, "READ");
    var candidates = records.candidates(c, input);
    records.audit(c, "DUPLICATE_CHECK", candidates.stream().map(item -> item.row().id()).toList());
    return candidates.stream()
        .map(item -> new Directory.Result(item.row(), item.scored()))
        .toList();
  }

  @Transactional
  public void ingest(RequestDataScope user, UUID key, ImportRow input) {
    var c = context(user, key, "IMPORT");
    if (!c.actor().equals(importer)) throw new AccessDeniedException("Pipeline identity required");
    var today = LocalDate.now(clock);
    boolean adult =
        !input.dateOfBirth().isAfter(today.minusYears(18))
            && !input.dateOfBirth().isBefore(today.minusYears(150));
    var matches =
        records.candidates(
            c, new Directory.Duplicate(input.mobile(), input.firstName(), input.dateOfBirth()));
    var result =
        PatientImportPolicy.evaluate(
            new PatientImportPolicy.Evidence(
                true, true, true, records.allocated(c, input), true, adult, matches.isEmpty()));
    if (result != PatientImportPolicy.Result.REGISTER_WITH_UNKNOWN_DISCLOSURE)
      throw new IllegalArgumentException("Manual registration required");
    records.ingest(c, input);
  }
}
