package com.arkaa.patient.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.domain.PatientVisibility.Access;
import com.arkaa.patient.domain.PatientVisibility.Classification;
import com.arkaa.patient.domain.PatientVisibility.Operation;
import org.junit.jupiter.api.Test;

class PatientVisibilityTest {
  private static final Access ALLOWED = new Access(true, true, true);

  @Test
  void permits_onlyExplicitlyStandardPatientsCanBeDisclosed() {
    for (var operation : Operation.values()) {
      assertTrue(
          PatientVisibility.permits(
              Classification.STANDARD, false, false, false, operation, ALLOWED));
      assertFalse(
          PatientVisibility.permits(
              Classification.UNKNOWN, false, false, false, operation, ALLOWED));
      assertFalse(
          PatientVisibility.permits(
              Classification.RESTRICTED, false, false, false, operation, ALLOWED));
      assertFalse(PatientVisibility.permits(null, false, false, false, operation, ALLOWED));
    }
  }

  @Test
  void permits_protectedAndUnknownFlagsOverrideStandardClassification() {
    for (var operation : Operation.values()) {
      assertFalse(
          PatientVisibility.permits(
              Classification.STANDARD, true, false, false, operation, ALLOWED));
      assertFalse(
          PatientVisibility.permits(
              Classification.STANDARD, false, true, false, operation, ALLOWED));
      assertFalse(
          PatientVisibility.permits(
              Classification.STANDARD, false, false, true, operation, ALLOWED));
    }
  }

  @Test
  void permits_selectedFacilityAndDisclosurePermissionAreRequired() {
    for (var operation : Operation.values()) {
      assertFalse(
          PatientVisibility.permits(
              Classification.STANDARD,
              false,
              false,
              false,
              operation,
              new Access(false, true, true)));
      assertFalse(
          PatientVisibility.permits(
              Classification.STANDARD,
              false,
              false,
              false,
              operation,
              new Access(true, false, true)));
    }
  }

  @Test
  void permits_exportRequiresItsOwnGrant() {
    var readOnly = new Access(true, true, false);

    assertTrue(
        PatientVisibility.permits(
            Classification.STANDARD, false, false, false, Operation.LIST, readOnly));
    assertFalse(
        PatientVisibility.permits(
            Classification.STANDARD, false, false, false, Operation.EXPORT, readOnly));
  }
}
