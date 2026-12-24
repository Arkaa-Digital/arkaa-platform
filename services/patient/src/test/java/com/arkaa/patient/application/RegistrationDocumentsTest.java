package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import com.arkaa.patient.application.RegistrationDocuments.PatientNotFound;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Issue;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Reason;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Refusal;
import com.arkaa.patient.domain.PrintedDocumentPolicy.RefusedException;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

class RegistrationDocumentsTest
    implements RegistrationDocuments.Store, RegistrationDocuments.Renderer {
  private static final String CARD = "PATIENT_CARD";
  private final UUID tenant = UUID.randomUUID(), actor = UUID.randomUUID();
  private final UUID patient = UUID.randomUUID(), key = UUID.randomUUID();
  private final RegistrationDocuments service = new RegistrationDocuments(this, this);
  private final List<String> recorded = new ArrayList<>();
  private final List<String> audited = new ArrayList<>();
  private OptionalInt last = OptionalInt.empty();
  private boolean visible = true;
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
    return visible && c.tenant().equals(tenant) && id.equals(patient);
  }

  @Override
  public OptionalInt lastReprint(Context c, UUID id, String type) {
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
  public RegistrationDocuments.Rendered render(Context c, UUID id, String type, int reprintNo) {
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
}
