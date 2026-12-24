package com.arkaa.encounter.application;

import com.arkaa.encounter.application.EncounterRepository.CareEpisode;
import com.arkaa.encounter.application.EncounterRepository.Encounter;
import com.arkaa.encounter.domain.CareEpisodeInput;
import com.arkaa.encounter.domain.EncounterInput;
import com.arkaa.encounter.domain.EncounterStatus;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.persistence.PersistenceContext;
import java.net.URI;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Encounters and care episodes of the current facility (CORE-020). Patients must be known to this
 * service; finished encounters and closed episodes never change.
 */
@Service
@Transactional(readOnly = true)
public class Encounters {
  /** The request cannot be applied as sent; the code names the rule. */
  public static final class Refused extends RuntimeException {
    private final String code;

    public Refused(String code, String message) {
      super(message);
      this.code = code;
    }

    public String code() {
      return code;
    }
  }

  /** The record changed or is final, or the request key belongs to another request. */
  public static final class Conflict extends RuntimeException {
    public Conflict(String message) {
      super(message);
    }
  }

  private static final String TRACE = "00-(?!0{32}-)[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}";
  private final EncounterRepository records;
  private final EventPublisher events;
  private final Clock clock;
  private final UuidV7 ids;
  private final AccessAudit audit;

  Encounters(EncounterRepository records, EventPublisher events, Clock clock, AccessAudit audit) {
    this.records = records;
    this.events = events;
    this.clock = clock;
    this.ids = new UuidV7(clock);
    this.audit = audit;
  }

  /** Reads are audited, so they run in a writable transaction. */
  @Transactional
  public Optional<Encounter> read(UUID tenant, UUID facility, UUID id, String trace) {
    var found = find(tenant, facility, id);
    found.ifPresent(e -> audit.record("VIEW", subject(e, trace), Map.of(), Map.of(), "read"));
    return found;
  }

  @Transactional
  public Optional<CareEpisode> readEpisode(UUID tenant, UUID facility, UUID id, String trace) {
    var found = findEpisode(tenant, facility, id);
    found.ifPresent(e -> audit.record("VIEW", subject(e, trace), Map.of(), Map.of(), "read"));
    return found;
  }

  private AccessAudit.Subject subject(Encounter e, String trace) {
    return new AccessAudit.Subject(
        "ENCOUNTER", e.id(), e.facilityId(), e.details().patientId(), traceId(trace));
  }

  private AccessAudit.Subject subject(CareEpisode e, String trace) {
    return new AccessAudit.Subject(
        "CARE_EPISODE", e.id(), e.facilityId(), e.details().patientId(), traceId(trace));
  }

  public Optional<Encounter> find(UUID tenant, UUID facility, UUID id) {
    return records.find(tenant, id).filter(e -> e.facilityId().equals(facility));
  }

  @Transactional
  public Encounter start(
      UUID tenant, UUID facility, UUID actor, UUID request, EncounterInput input, String trace) {
    var replay = records.findByRequest(tenant, request);
    if (replay.isPresent()) return same(replay.get(), facility, input);
    if (!records.activePatient(tenant, input.patientId())) {
      throw new Refused("ENC-PATIENT-UNKNOWN", "The patient is not known to this facility");
    }
    if (input.parentEncounterId() != null
        && find(tenant, facility, input.parentEncounterId())
            .filter(parent -> parent.details().patientId().equals(input.patientId()))
            .isEmpty()) {
      throw new Refused("ENC-PARENT-INVALID", "The linked encounter is not this patient's");
    }
    if (input.careEpisodeId() != null
        && findEpisode(tenant, facility, input.careEpisodeId())
            .filter(e -> "OPEN".equals(e.status()))
            .filter(e -> e.details().patientId().equals(input.patientId()))
            .isEmpty()) {
      throw new Refused(
          "ENC-EPISODE-INVALID", "The care episode is not an open episode of this patient");
    }
    var id = ids.generate();
    var created = records.insert(tenant, facility, actor, id, request, input, clock.instant());
    if (created.isPresent()) {
      var e = created.get();
      publish(e, "enc.encounter.started.v1", trace);
      audit.record(
          "CREATE", subject(e, trace), Map.of(), Map.of("status", e.status().name()), "start");
      return e;
    }
    return same(records.findByRequest(tenant, request).orElseThrow(), facility, input);
  }

  private static Encounter same(Encounter prior, UUID facility, EncounterInput input) {
    if (!prior.details().equals(input) || !prior.facilityId().equals(facility)) {
      throw new Conflict("The request key belongs to another encounter");
    }
    return prior;
  }

  @Transactional
  public Optional<Encounter> finish(
      UUID tenant,
      UUID facility,
      UUID actor,
      UUID id,
      long version,
      EncounterStatus status,
      String trace) {
    var current = find(tenant, facility, id);
    if (current.isEmpty()) return Optional.empty();
    if (!current.get().status().canFinishAs(status)) {
      throw new Conflict("The encounter is already finished");
    }
    var finished =
        records
            .finish(tenant, actor, id, version, status, clock.instant())
            .orElseThrow(() -> new Conflict("The encounter changed; reload it"));
    publish(finished, "enc.encounter.finished.v1", trace);
    audit.record(
        "UPDATE",
        subject(finished, trace),
        Map.of("status", current.get().status().name()),
        Map.of("status", finished.status().name()),
        "finish");
    return Optional.of(finished);
  }

  public Optional<CareEpisode> findEpisode(UUID tenant, UUID facility, UUID id) {
    return records.findEpisode(tenant, id).filter(e -> e.facilityId().equals(facility));
  }

  @Transactional
  public CareEpisode openEpisode(
      UUID tenant,
      UUID facility,
      UUID actor,
      UUID request,
      CareEpisodeInput input,
      String trace) {
    var replay = records.findEpisodeByRequest(tenant, request);
    if (replay.isPresent()) return sameEpisode(replay.get(), facility, input);
    if (!records.activePatient(tenant, input.patientId())) {
      throw new Refused("ENC-PATIENT-UNKNOWN", "The patient is not known to this facility");
    }
    var created =
        records.insertEpisode(
            tenant, facility, actor, ids.generate(), request, input, clock.instant());
    if (created.isPresent()) {
      var e = created.get();
      audit.record("CREATE", subject(e, trace), Map.of(), Map.of("status", e.status()), "open");
      return e;
    }
    return sameEpisode(
        records.findEpisodeByRequest(tenant, request).orElseThrow(), facility, input);
  }

  private static CareEpisode sameEpisode(CareEpisode prior, UUID facility, CareEpisodeInput input) {
    if (!prior.details().equals(input) || !prior.facilityId().equals(facility)) {
      throw new Conflict("The request key belongs to another care episode");
    }
    return prior;
  }

  @Transactional
  public Optional<CareEpisode> closeEpisode(
      UUID tenant, UUID facility, UUID actor, UUID id, long version, String trace) {
    var current = findEpisode(tenant, facility, id);
    if (current.isEmpty()) return Optional.empty();
    if (!"OPEN".equals(current.get().status())) {
      throw new Conflict("The care episode is already closed");
    }
    var closed =
        records
            .closeEpisode(tenant, actor, id, version, clock.instant())
            .orElseThrow(() -> new Conflict("The care episode changed; reload it"));
    audit.record(
        "UPDATE",
        subject(closed, trace),
        Map.of("status", "OPEN"),
        Map.of("status", closed.status()),
        "close");
    return Optional.of(closed);
  }

  private String traceId(String trace) {
    return trace != null && trace.matches(TRACE)
        ? trace.substring(3, 35)
        : ids.generate().toString().replace("-", "");
  }

  private void publish(Encounter encounter, String type, String trace) {
    var scope = PersistenceContext.require();
    String traceId = traceId(trace);
    events.publish(
        new EventEnvelope(
            ids.generate(),
            URI.create("/encounter"),
            type,
            clock.instant(),
            scope.tenant().tenantId(),
            encounter.facilityId(),
            scope.actorId(),
            traceId,
            encounter.id().toString(),
            Map.of(
                "encounterId", encounter.id(),
                "patientId", encounter.details().patientId(),
                "encounterType", encounter.details().encounterType().name(),
                "status", encounter.status().name())));
  }
}
