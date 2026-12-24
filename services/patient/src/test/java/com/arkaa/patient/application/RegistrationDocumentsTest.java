package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.RegistrationDocuments.AlreadyIssued;
import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import com.arkaa.patient.application.RegistrationDocuments.PatientNotActive;
import com.arkaa.patient.application.RegistrationDocuments.PatientNotFound;
import com.arkaa.patient.application.RegistrationDocuments.Printed;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Issue;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Reason;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Refusal;
import com.arkaa.patient.domain.PrintedDocumentPolicy.RefusedException;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;

class RegistrationDocumentsTest
    implements RegistrationDocuments.Store, RegistrationDocuments.Renderer, EventPublisher {
  private static final String CARD = "PATIENT_CARD";
  private final UUID tenant = UUID.randomUUID(), actor = UUID.randomUUID();
  private final UUID patient = UUID.randomUUID(), key = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-12-25T04:00:00Z");
  private final RegistrationDocuments service =
      new RegistrationDocuments(
          this,
          this,
          this::inTransaction,
          this,
          Clock.fixed(NOW, ZoneOffset.UTC));
  private final List<EventEnvelope> published = new ArrayList<>();
  private final List<Printed> issued = new ArrayList<>();
  private final List<String> reads = new ArrayList<>();
  private boolean open;
  private Printed replay;

  private <T> T inTransaction(TransactionCallback<T> work) {
    open = true;
    try {
      return work.doInTransaction(new SimpleTransactionStatus());
    } finally {
      open = false;
    }
  }

  /** The tenant is set only inside a transaction, so every read must run in one. */
  private void requireTransaction() {
    if (!open) throw new AssertionError("read outside the tenant transaction");
  }

  @Override
  public Optional<Printed> issuedWith(Context c) {
    requireTransaction();
    return Optional.ofNullable(replay);
  }
  private final List<String> recorded = new ArrayList<>();
  private final List<String> audited = new ArrayList<>();
  private OptionalInt last = OptionalInt.empty();
  private boolean visible = true;
  private boolean active = true;
  private final List<String> calls = new ArrayList<>();
  private boolean rendererDown;

  private RequestDataScope user(Map<String, Scope> grants) {
    return new RequestDataScope(
        new TenantContext(tenant), new FacilityContext(UUID.randomUUID()), actor, null, grants);
  }

  private RequestDataScope printer() {
    return user(Map.of("PAT.CARD.PRINT", Scope.FACILITY));
  }

  @Override
  public boolean visible(Context c, UUID id) {
    requireTransaction();
    return visible && c.tenant().equals(tenant) && id.equals(patient);
  }

  @Override
  public boolean active(Context c, UUID id) {
    requireTransaction();
    return active;
  }

  @Override
  public void lock(Context c, UUID id, String type) {
    calls.add("lock:" + type);
  }

  @Override
  public OptionalInt lastReprint(Context c, UUID id, String type) {
    calls.add("last:" + type);
    return last;
  }

  @Override
  public void record(Context c, UUID id, String type, UUID document, Issue issue) {
    recorded.add(type + "#" + issue.reprintNo() + ":" + issue.reason());
  }

  @Override
  public void audit(Context c, UUID id, String type, Issue issue) {
    audited.add(c.actor() + ":" + type + "#" + issue.reprintNo() + ":" + issue.reason());
  }

  @Override
  public List<Printed> printed(Context c, UUID id, UUID before, int limit) {
    requireTransaction();
    reads.add("page:" + before + ":" + limit);
    return issued.stream()
        .filter(p -> before == null || p.id().compareTo(before) < 0)
        .limit(limit)
        .toList();
  }

  @Override
  public void auditRead(Context c, UUID id) {
    requireTransaction();
    reads.add("audit:" + c.actor());
  }

  @Override
  public void publish(EventEnvelope event) {
    published.add(event);
  }

  private Printed printedRow(long order) {
    return new Printed(new UUID(0, order), UUID.randomUUID(), CARD, (int) order, null, NOW, actor);
  }

  @Override
  public RegistrationDocuments.Rendered render(Context c, UUID id, String type, int reprintNo) {
    calls.add("render:" + type);
    if (rendererDown) throw new DocumentServiceUnavailable();
    return new RegistrationDocuments.Rendered(UUID.randomUUID(), "https://files.example/d");
  }

  @Test
  void theFirstCardIsIssuedRecordedAndAudited() {
    var issued = service.issue(printer(), key, patient, CARD, null, null);
    assertEquals(0, issued.reprintNo());
    assertEquals(List.of("PATIENT_CARD#0:null"), recorded);
    assertEquals(List.of(actor + ":PATIENT_CARD#0:null"), audited);
  }

  @Test
  void aReprintWithoutReasonIsRefusedAndALostCardIsReprintOne() {
    last = OptionalInt.of(0);
    var refused =
        assertThrows(
            RefusedException.class, () -> service.issue(printer(), key, patient, CARD, null, null));
    assertEquals(Refusal.REPRINT_REASON_REQUIRED, refused.refusal());
    assertTrue(recorded.isEmpty());
    var issued = service.issue(printer(), key, patient, CARD, Reason.LOST, null);
    assertEquals(1, issued.reprintNo());
    assertEquals(List.of(actor + ":PATIENT_CARD#1:LOST"), audited);
  }

  @Test
  void printingNeedsThePrintPermission() {
    var reader = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    assertThrows(
        AccessDeniedException.class, () -> service.issue(reader, key, patient, CARD, null, null));
    assertTrue(recorded.isEmpty());
  }

  @Test
  void aPatientOfAnotherTenantOrHiddenIsNotFound() {
    assertThrows(
        PatientNotFound.class,
        () -> service.issue(printer(), key, UUID.randomUUID(), CARD, null, null));
    visible = false;
    assertThrows(
        PatientNotFound.class, () -> service.issue(printer(), key, patient, CARD, null, null));
    assertTrue(recorded.isEmpty());
  }

  @Test
  void anUnknownDocumentTypeIsRefused() {
    assertThrows(
        IllegalArgumentException.class,
        () -> service.issue(printer(), key, patient, "DISCHARGE", null, null));
  }

  @Test
  void whenTheDocumentServiceIsDownNothingIsRecorded() {
    rendererDown = true;
    assertThrows(
        DocumentServiceUnavailable.class,
        () -> service.issue(printer(), key, patient, "PATIENT_REG_SLIP", null, null));
    assertTrue(recorded.isEmpty());
    assertTrue(audited.isEmpty());
  }

  @Test
  void anInactivePatientIsNotActiveAndNothingIsRenderedOrRecorded() {
    active = false;
    assertThrows(
        PatientNotActive.class, () -> service.issue(printer(), key, patient, CARD, null, null));
    assertTrue(calls.isEmpty());
    assertTrue(recorded.isEmpty());
    assertTrue(audited.isEmpty());
  }

  @Test
  void theReprintNumberIsReadUnderTheLockBeforeRendering() {
    service.issue(printer(), key, patient, CARD, null, null);
    assertEquals(List.of("lock:PATIENT_CARD", "last:PATIENT_CARD", "render:PATIENT_CARD"), calls);
  }

  @Test
  void anIssueAnnouncesTheDocumentWithIdentifiersOnly() {
    service.issue(printer(), key, patient, CARD, null, null);
    assertEquals(1, published.size());
    var event = published.getFirst();
    assertEquals("pat.patient.document-issued.v1", event.type());
    assertEquals(tenant, event.tenantId());
    assertEquals(actor, event.actorId());
    assertEquals(NOW, event.occurredAt());
    assertEquals(patient.toString(), event.subject());
    assertEquals(Map.of("patientId", patient, "documentType", CARD, "reprintNo", 0), event.data());
  }

  @Test
  void nothingIsAnnouncedWhenTheDocumentIsNotRenderedOrTheReprintIsRefused() {
    rendererDown = true;
    assertThrows(
        DocumentServiceUnavailable.class,
        () -> service.issue(printer(), key, patient, CARD, null, null));
    rendererDown = false;
    last = OptionalInt.of(0);
    assertThrows(
        RefusedException.class, () -> service.issue(printer(), key, patient, CARD, null, null));
    assertTrue(published.isEmpty());
  }

  @Test
  void printedDocumentsAreListedNewestFirstInPagesAndTheReadIsAudited() {
    for (long n = 60; n >= 1; n--) {
      issued.add(printedRow(n));
    }
    var reader = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    var first = service.printed(reader, key, patient, null);
    assertEquals(50, first.items().size());
    assertEquals(60, first.items().getFirst().reprintNo());
    var second = service.printed(reader, key, patient, first.nextCursor());
    assertEquals(10, second.items().size());
    assertEquals(1, second.items().getLast().reprintNo());
    assertNull(second.nextCursor());
    var audits = reads.stream().filter(r -> r.startsWith("audit:")).toList();
    assertEquals(List.of("audit:" + actor, "audit:" + actor), audits);
  }

  @Test
  void listingNeedsReadAccessAndAVisiblePatient() {
    assertThrows(AccessDeniedException.class, () -> service.printed(printer(), key, patient, null));
    var reader = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    assertThrows(
        PatientNotFound.class, () -> service.printed(reader, key, UUID.randomUUID(), null));
    assertTrue(reads.isEmpty());
  }

  @Test
  void aCursorThatIsNotOneOfOursIsRefused() {
    var reader = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.printed(reader, key, patient, "not-a-cursor"));
    assertTrue(reads.isEmpty());
  }

  @Test
  void aRepeatedIdempotencyKeyPrintsRecordsAndAnnouncesNothingAgain() {
    replay = printedRow(2);
    var refused =
        assertThrows(
            AlreadyIssued.class,
            () -> service.issue(printer(), key, patient, CARD, Reason.LOST, null));
    assertEquals(replay.documentId(), refused.documentId());
    assertEquals(2, refused.reprintNo());
    assertEquals(List.of("lock:PATIENT_CARD"), calls);
    assertTrue(recorded.isEmpty());
    assertTrue(audited.isEmpty());
    assertTrue(published.isEmpty());
  }
}
