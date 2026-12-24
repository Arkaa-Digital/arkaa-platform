package com.arkaa.patient.adapter.out.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.patient.adapter.out.document.DocumentServiceClient.Request;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import com.arkaa.patient.application.RegistrationDocuments.PatientNotFound;
import com.arkaa.patient.application.RegistrationDocuments.Rendered;
import com.arkaa.patient.domain.RegistrationDocumentFields.Patient;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DocumentRendererTest {
  private static final Context C =
      new Context(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private static final UUID PATIENT_ID = UUID.randomUUID();
  private static final Patient PATIENT =
      new Patient(
          "KH-000123",
          "Imran Shaikh",
          58,
          false,
          "MALE",
          "98XXXXXX10",
          "XXXX XXXX 0124",
          "91-1234-5678-9012");
  private static final Rendered RENDERED =
      new Rendered(UUID.randomUUID(), "https://documents.example/d/1");

  private Request sent;
  private UUID sentTenant;
  private UUID sentFacility;
  private UUID sentKey;

  private DocumentRenderer renderer(Optional<Patient> patient, Optional<String> hospital) {
    return new DocumentRenderer(
        (c, id) -> id.equals(PATIENT_ID) && c.equals(C) ? patient : Optional.empty(),
        (tenant, facility) ->
            tenant.equals(C.tenant()) && facility.equals(C.facility())
                ? hospital
                : Optional.empty(),
        (tenant, facility, key, request) -> {
          sentTenant = tenant;
          sentFacility = facility;
          sentKey = key;
          sent = request;
          return RENDERED;
        });
  }

  @Test
  void theSlipIsRenderedWithTheMaskedFieldsForTheSelectedFacility() {
    var rendered =
        renderer(Optional.of(PATIENT), Optional.of(" Sunrise Hospital "))
            .render(C, PATIENT_ID, "PATIENT_REG_SLIP", 2);
    assertSame(RENDERED, rendered);
    assertEquals(C.tenant(), sentTenant);
    assertEquals(C.facility(), sentFacility);
    assertEquals(C.key(), sentKey);
    assertEquals("PATIENT_REG_SLIP", sent.templateCode());
    assertEquals("en", sent.language());
    assertEquals("PATIENT", sent.entityType());
    assertEquals(PATIENT_ID, sent.entityId());
    assertEquals(PATIENT_ID, sent.patientId());
    assertEquals("KH-000123/SLIP/2", sent.documentNumber());
    assertEquals("Sunrise Hospital", sent.hospital());
    assertEquals("XXXX XXXX 0124", sent.fields().get("aadhaar"));
    assertEquals("XX-XXXX-XXXX-9012", sent.fields().get("abha"));
  }

  @Test
  void theCardCarriesNoAadhaarOrAbha() {
    renderer(Optional.of(PATIENT), Optional.of("Sunrise Hospital"))
        .render(C, PATIENT_ID, "PATIENT_CARD", 0);
    assertEquals("KH-000123/CARD/0", sent.documentNumber());
    assertFalse(sent.fields().containsKey("aadhaar"));
    assertFalse(sent.fields().containsKey("abha"));
  }

  @Test
  void aPatientTheCallerCannotSeeIsNotFoundAndNothingIsSent() {
    assertThrows(
        PatientNotFound.class,
        () ->
            renderer(Optional.empty(), Optional.of("Sunrise Hospital"))
                .render(C, PATIENT_ID, "PATIENT_CARD", 0));
    assertNull(sent);
  }

  @Test
  void withoutAKnownFacilityNameNothingIsRendered() {
    assertThrows(
        DocumentServiceUnavailable.class,
        () ->
            renderer(Optional.of(PATIENT), Optional.of("  "))
                .render(C, PATIENT_ID, "PATIENT_CARD", 0));
    assertThrows(
        DocumentServiceUnavailable.class,
        () ->
            renderer(Optional.of(PATIENT), Optional.empty())
                .render(C, PATIENT_ID, "PATIENT_CARD", 0));
    assertNull(sent);
  }

  @Test
  void anUnknownDocumentTypeIsRefusedBeforeAnythingIsSent() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            renderer(Optional.of(PATIENT), Optional.of("Sunrise Hospital"))
                .render(C, PATIENT_ID, "OTHER", 0));
    assertNull(sent);
  }

  @Test
  void dependenciesAreRequired() {
    assertThrows(
        NullPointerException.class,
        () -> new DocumentRenderer(null, (t, f) -> Optional.empty(), (t, f, k, r) -> RENDERED));
  }
}
