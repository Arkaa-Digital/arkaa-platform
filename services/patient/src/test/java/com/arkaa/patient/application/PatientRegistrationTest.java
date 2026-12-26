package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

class PatientRegistrationTest implements Registrations {
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-12-24T04:00:00Z"), ZoneOffset.UTC);
  private final UUID actor = UUID.randomUUID();
  private final UUID patient = UUID.randomUUID();
  private final UUID mobileAndName = UUID.randomUUID();
  private final UUID birthOnly = UUID.randomUUID();
  private final List<String> audits = new ArrayList<>();
  private final List<EventEnvelope> events = new ArrayList<>();
  private final List<UUID> recorded = new ArrayList<>();
  private Registered earlier;
  private boolean series = true;

  private final PatientRegistration service =
      new PatientRegistration(this, directory(), events::add, CLOCK);

  private final Registration input =
      new Registration("Asha", "Rao", "FEMALE", "9876543210", LocalDate.of(1990, 5, 1));

  private Directory directory() {
    return new Directory() {
      @Override
      public List<Row> search(Context c, Filter f) {
        throw new UnsupportedOperationException();
      }

      @Override
      public List<Candidate> candidates(Context c, Duplicate d) {
        throw new UnsupportedOperationException();
      }

      @Override
      public void audit(Context c, String operation, List<UUID> patients) {
        audits.add(operation + ":" + patients);
      }

      @Override
      public void auditExport(Context c, UUID exportId, List<UUID> patients) {
        throw new UnsupportedOperationException();
      }

      @Override
      public boolean allocated(Context c, ImportRow row) {
        throw new UnsupportedOperationException();
      }

      @Override
      public void ingest(Context c, ImportRow row) {
        throw new UnsupportedOperationException();
      }
    };
  }

  private RequestDataScope user(Map<String, Scope> grants) {
    return new RequestDataScope(
        new TenantContext(UUID.randomUUID()),
        new FacilityContext(UUID.randomUUID()),
        actor,
        null,
        grants);
  }

  @Override
  public Optional<Registered> byRequest(Context context) {
    return Optional.ofNullable(earlier);
  }

  @Override
  public Optional<String> nextUhid(Context context) {
    return series ? Optional.of("OPD00000001") : Optional.empty();
  }

  @Override
  public UUID register(Context context, Registration registration, String uhid) {
    return patient;
  }

  @Override
  public List<Suspect> suspects(Context context, Registration registration, UUID registered) {
    return List.of(
        new Suspect(mobileAndName, true, true, false), new Suspect(birthOnly, false, false, true));
  }

  @Override
  public void recordSuspect(Context context, UUID registered, UUID candidate, int score) {
    recorded.add(candidate);
  }

  @Override
  public Optional<Details> details(Context context, UUID id) {
    return id.equals(patient)
        ? Optional.of(
            new Details(
                patient,
                "OPD00000001",
                "Asha Rao",
                "FEMALE",
                LocalDate.of(1990, 5, 1),
                null,
                "9876543210",
                "ACTIVE",
                CLOCK.instant(),
                false))
        : Optional.empty();
  }

  @Test
  void detailsAreMaskedAuditedAndHiddenWithoutAccess() {
    var reader = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    UUID key = UUID.randomUUID();

    var found = service.details(reader, key, patient);

    assertEquals("98XXXXXX10", found.mobile());
    assertEquals("Asha Rao", found.name());
    assertEquals(List.of("READ:[" + patient + "]"), audits);
    assertEquals("Details[redacted]", found.toString());
    var missing =
        assertThrows(PatientRegistration.NotFound.class, () -> service.details(reader, key, actor));
    assertEquals("PATIENT_NOT_FOUND", missing.getMessage());
    var creator = user(Map.of("PAT.PATIENT.CREATE", Scope.FACILITY));
    assertThrows(AccessDeniedException.class, () -> service.details(creator, key, patient));
    assertEquals(1, audits.size());
  }

  @Test
  void registersRecordsSuspectsAuditsAndAnnouncesWithIdentifiersOnly() {
    var front = user(Map.of("PAT.PATIENT.CREATE", Scope.FACILITY));

    var registered = service.register(front, UUID.randomUUID(), input);

    assertEquals(patient, registered.id());
    assertEquals("OPD00000001", registered.uhid());
    assertEquals("98XXXXXX10", registered.mobile());
    assertEquals(List.of(mobileAndName), recorded);
    assertEquals(List.of("REGISTER:[" + patient + "]"), audits);
    var event = events.getFirst();
    assertEquals("pat.patient.registered.v1", event.type());
    assertEquals(patient.toString(), event.subject());
    assertEquals(Map.of("patientId", patient), event.data());
    assertEquals(front.facility().facilityId(), event.facilityId());
    assertEquals(actor, event.actorId());
    assertEquals(CLOCK.instant(), event.occurredAt());
  }

  @Test
  void repeatedRequestReturnsTheSamePatientWithoutSideEffects() {
    earlier = new Registered(patient, "OPD00000001", "9876543210");

    var tenantWide = user(Map.of("PAT.PATIENT.CREATE", Scope.TENANT));
    var again = service.register(tenantWide, UUID.randomUUID(), input);

    assertEquals("98XXXXXX10", again.mobile());
    assertTrue(events.isEmpty());
    assertTrue(audits.isEmpty());
  }

  @Test
  void refusesWithoutPermissionSeriesOrPlausibleBirthDate() {
    UUID key = UUID.randomUUID();
    assertThrows(AccessDeniedException.class, () -> service.register(user(Map.of()), key, input));
    var own = user(Map.of("PAT.PATIENT.CREATE", Scope.OWN));
    assertThrows(AccessDeniedException.class, () -> service.register(own, key, input));
    var front = user(Map.of("PAT.PATIENT.CREATE", Scope.FACILITY));
    var unborn = new Registration("Asha", null, "FEMALE", "9876543210", LocalDate.of(2027, 1, 1));
    assertThrows(IllegalArgumentException.class, () -> service.register(front, key, unborn));
    var ancient = new Registration("Asha", null, "FEMALE", "9876543210", LocalDate.of(1800, 1, 1));
    assertThrows(IllegalArgumentException.class, () -> service.register(front, key, ancient));
    series = false;
    var failure =
        assertThrows(
            PatientRegistration.SeriesMissing.class, () -> service.register(front, key, input));
    assertEquals("UHID_SERIES_MISSING", failure.getMessage());
    assertTrue(events.isEmpty());
  }

  @Test
  void registrationValidatesFieldsAndRedactsItself() {
    var born = LocalDate.of(1990, 5, 1);
    assertEquals("Asha Rao", input.fullName());
    assertEquals("Asha", new Registration("Asha", null, "FEMALE", "9876543210", born).fullName());
    assertEquals("Registration[redacted]", input.toString());
    assertEquals("Registered[redacted]", new Registered(patient, "X", "9876543210").toString());
    List<Runnable> invalid =
        List.of(
            () -> new Registration(null, null, "FEMALE", "9876543210", born),
            () -> new Registration("1", null, "FEMALE", "9876543210", born),
            () -> new Registration("Asha", "2", "FEMALE", "9876543210", born),
            () -> new Registration("Asha", null, null, "9876543210", born),
            () -> new Registration("Asha", null, "X", "9876543210", born),
            () -> new Registration("Asha", null, "FEMALE", null, born),
            () -> new Registration("Asha", null, "FEMALE", "1234567890", born),
            () -> new Registration("Asha", null, "FEMALE", "9876543210", null));
    invalid.forEach(bad -> assertThrows(IllegalArgumentException.class, bad::run));
  }
}
