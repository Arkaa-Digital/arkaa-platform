package com.arkaa.patient.application;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.Registrations.Registered;
import com.arkaa.patient.domain.DuplicatePatientPolicy;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

/** Registers a patient at the registrar's facility and announces it with identifiers only. */
public class PatientRegistration {
  /** The facility has no UHID series; an administrator must provision one. */
  public static final class SeriesMissing extends RuntimeException {
    private static final long serialVersionUID = 1L;

    SeriesMissing() {
      super("UHID_SERIES_MISSING");
    }
  }

  /** A record of the tenant matches on a verified identifier; the match itself is not revealed. */
  public static final class DuplicateRefused extends RuntimeException {
    private static final long serialVersionUID = 1L;

    DuplicateRefused() {
      super("PATIENT_DUPLICATE");
    }
  }

  private final Registrations records;
  private final Directory directory;
  private final EventPublisher events;
  private final Clock clock;
  private final UuidV7 ids = new UuidV7();

  public PatientRegistration(
      Registrations records, Directory directory, EventPublisher events, Clock clock) {
    this.records = records;
    this.directory = directory;
    this.events = events;
    this.clock = clock;
  }

  @Transactional
  public Registered register(RequestDataScope user, UUID key, Registration input) {
    Scope scope = user.permissions().get("PAT.PATIENT.CREATE");
    if (scope != Scope.FACILITY && scope != Scope.TENANT) {
      throw new AccessDeniedException("Facility access required");
    }
    var c =
        new Context(user.tenant().tenantId(), user.facility().facilityId(), user.actorId(), key);
    var earlier = records.byRequest(c);
    if (earlier.isPresent()) {
      return masked(earlier.get());
    }
    var today = LocalDate.now(clock);
    // The clock is UTC; a facility east of UTC may already be on the next day.
    if (input.dateOfBirth().isAfter(today.plusDays(1))
        || input.dateOfBirth().isBefore(today.minusYears(150))) {
      throw new IllegalArgumentException();
    }
    String uhid = records.nextUhid(c).orElseThrow(SeriesMissing::new);
    UUID id = records.register(c, input, uhid);
    for (var suspect : records.suspects(c, input, id)) {
      var match =
          DuplicatePatientPolicy.evaluate(
              new DuplicatePatientPolicy.Evidence(
                  false, suspect.mobile(), suspect.name(), suspect.birth(), false, false));
      if (match.result() == DuplicatePatientPolicy.Result.BLOCK) {
        throw new DuplicateRefused();
      }
      if (match.result() == DuplicatePatientPolicy.Result.REVIEW) {
        records.recordSuspect(c, id, suspect.id(), match.score());
      }
    }
    directory.audit(c, "REGISTER", List.of(id));
    events.publish(
        new EventEnvelope(
            ids.generate(),
            URI.create("/patient"),
            "pat.patient.registered.v1",
            clock.instant(),
            c.tenant(),
            c.facility(),
            c.actor(),
            ids.generate().toString().replace("-", ""),
            id.toString(),
            Map.of("patientId", id)));
    return masked(new Registered(id, uhid, input.mobile()));
  }

  private static Registered masked(Registered registered) {
    String mobile = registered.mobile();
    return new Registered(
        registered.id(), registered.uhid(), "XXXXXX" + mobile.substring(mobile.length() - 4));
  }
}
