package com.arkaa.patient.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.arkaa.patient.domain.PatientImportPolicy.Evidence;
import com.arkaa.patient.domain.PatientImportPolicy.Result;
import org.junit.jupiter.api.Test;

class PatientImportPolicyTest {
  @Test
  void evaluate_requiresTrustedPipelineFacilityAndImportPermission() {
    assertEquals(
        Result.DENIED,
        PatientImportPolicy.evaluate(new Evidence(false, true, true, true, true, true, true)));
    assertEquals(
        Result.DENIED,
        PatientImportPolicy.evaluate(new Evidence(true, false, true, true, true, true, true)));
    assertEquals(
        Result.DENIED,
        PatientImportPolicy.evaluate(new Evidence(true, true, false, true, true, true, true)));
  }

  @Test
  void evaluate_uncertainRowsGoToManualRegistration() {
    assertEquals(
        Result.MANUAL_REGISTRATION,
        PatientImportPolicy.evaluate(new Evidence(true, true, true, false, true, true, true)));
    assertEquals(
        Result.MANUAL_REGISTRATION,
        PatientImportPolicy.evaluate(new Evidence(true, true, true, true, false, true, true)));
    assertEquals(
        Result.MANUAL_REGISTRATION,
        PatientImportPolicy.evaluate(new Evidence(true, true, true, true, true, false, true)));
    assertEquals(
        Result.MANUAL_REGISTRATION,
        PatientImportPolicy.evaluate(new Evidence(true, true, true, true, true, true, false)));
  }

  @Test
  void evaluate_verifiedRowsCanBeRegisteredWithUnknownDisclosure() {
    assertEquals(
        Result.REGISTER_WITH_UNKNOWN_DISCLOSURE,
        PatientImportPolicy.evaluate(new Evidence(true, true, true, true, true, true, true)));
  }
}
