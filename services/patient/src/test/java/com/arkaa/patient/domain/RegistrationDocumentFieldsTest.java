package com.arkaa.patient.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.domain.RegistrationDocumentFields.Patient;
import org.junit.jupiter.api.Test;

class RegistrationDocumentFieldsTest {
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

  @Test
  void theCardShowsNameUhidAgeSexAndTheMaskedMobileOnly() {
    var fields = RegistrationDocumentFields.of("PATIENT_CARD", PATIENT);
    assertEquals("Imran Shaikh", fields.get("patientName"));
    assertEquals("KH-000123", fields.get("uhid"));
    assertEquals("58 Y / Male", fields.get("ageSex"));
    assertEquals("98XXXXXX10", fields.get("mobile"));
    assertFalse(fields.containsKey("aadhaar"));
    assertFalse(fields.containsKey("abha"));
  }

  @Test
  void theSlipShowsOnlyTheLastFourDigitsOfAadhaarAndAbha() {
    var fields = RegistrationDocumentFields.of("PATIENT_REG_SLIP", PATIENT);
    assertEquals("XXXX XXXX 0124", fields.get("aadhaar"));
    assertEquals("XX-XXXX-XXXX-9012", fields.get("abha"));
    String printed = String.join(" ", fields.values());
    assertFalse(printed.contains("1234"));
    assertFalse(printed.contains("5678"));
  }

  @Test
  void aReprintCarriesItsNumberAndAFirstIssueCarriesNone() {
    assertEquals(
        "REPRINT 1", RegistrationDocumentFields.of("PATIENT_CARD", PATIENT, 1).get("reprint"));
    assertEquals(
        "REPRINT 3", RegistrationDocumentFields.of("PATIENT_REG_SLIP", PATIENT, 3).get("reprint"));
    assertFalse(RegistrationDocumentFields.of("PATIENT_CARD", PATIENT, 0).containsKey("reprint"));
    assertThrows(
        IllegalArgumentException.class,
        () -> RegistrationDocumentFields.of("PATIENT_CARD", PATIENT, -1));
  }

  @Test
  void anAbhaNumberWithoutSeparatorsIsMaskedTheSameWay() {
    var bare = withAbha("91123456789012");
    assertEquals(
        "XX-XXXX-XXXX-9012", RegistrationDocumentFields.of("PATIENT_REG_SLIP", bare).get("abha"));
  }

  @Test
  void anAbhaNumberAlreadyMaskedIsPrintedAsIs() {
    assertEquals(
        "XX-XXXX-XXXX-9012",
        RegistrationDocumentFields.of("PATIENT_REG_SLIP", withAbha("XX-XXXX-XXXX-9012"))
            .get("abha"));
  }

  @Test
  void anIdentifierThatIsNotInTheExpectedFormIsLeftOutNotPrinted() {
    var odd =
        new Patient(
            "KH-000123", "Imran Shaikh", 58, false, "MALE", "9876543210", "123456780124", "91-12");
    var fields = RegistrationDocumentFields.of("PATIENT_REG_SLIP", odd);
    assertFalse(fields.containsKey("mobile"));
    assertFalse(fields.containsKey("aadhaar"));
    assertFalse(fields.containsKey("abha"));
  }

  @Test
  void anEstimatedAgeIsMarkedAndAnUnknownSexIsLeftOut() {
    var estimated =
        new Patient("KH-000124", "Asha Rao", 40, true, "UNKNOWN_CODE", null, null, null);
    var fields = RegistrationDocumentFields.of("PATIENT_CARD", estimated);
    assertEquals("40 Y (est.)", fields.get("ageSex"));
    assertFalse(fields.containsKey("mobile"));
  }

  @Test
  void aPatientWithoutAgeShowsOnlyTheSex() {
    var noAge = new Patient("KH-000125", "Ravi Kumar", null, false, "FEMALE", null, null, null);
    assertEquals("Female", RegistrationDocumentFields.of("PATIENT_CARD", noAge).get("ageSex"));
  }

  @Test
  void anUnknownDocumentTypeIsRefused() {
    assertThrows(
        IllegalArgumentException.class, () -> RegistrationDocumentFields.of("OTHER", PATIENT));
  }

  @Test
  void aPatientWithoutUhidOrNameCannotBePrinted() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new Patient(" ", "Imran Shaikh", 58, false, "MALE", null, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new Patient("KH-000123", null, 58, false, "MALE", null, null, null));
  }

  @Test
  void thePatientDoesNotPrintItsIdentifiersWhenLogged() {
    assertTrue(PATIENT.toString().contains("redacted"));
    assertFalse(PATIENT.toString().contains("0124"));
  }

  private static Patient withAbha(String abha) {
    return new Patient(
        "KH-000123", "Imran Shaikh", 58, false, "MALE", "98XXXXXX10", "XXXX XXXX 0124", abha);
  }
}
