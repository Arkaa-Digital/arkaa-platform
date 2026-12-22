package com.arkaa.patient.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.domain.PatientVisibility.Access;
import com.arkaa.patient.domain.PatientVisibility.Classification;
import com.arkaa.patient.domain.PatientVisibility.Operation;
import org.junit.jupiter.api.Test;

class PatientVisibilityTest {
  @Test
  void permits_restrictedPatient_requiresVerifiedPatientAccess() {
    var noPatientAccess = new Access(true, true, false, false, false, false);
    var assigned = new Access(true, true, true, false, false, false);
    var emergency = new Access(true, true, false, true, false, false);

    for (var operation : new Operation[] {Operation.LIST, Operation.DUPLICATE_CHECK}) {
      assertFalse(PatientVisibility.permits(Classification.RESTRICTED, operation, noPatientAccess));
      assertTrue(PatientVisibility.permits(Classification.RESTRICTED, operation, assigned));
      assertTrue(PatientVisibility.permits(Classification.RESTRICTED, operation, emergency));
    }
  }

  @Test
  void permits_vipPatient_requiresDoctorAndPatientSpecificAccess() {
    var assignedNonDoctor = new Access(true, false, true, false, false, false);
    var assignedDoctor = new Access(true, true, true, false, false, false);

    assertFalse(PatientVisibility.permits(Classification.VIP, Operation.LIST, assignedNonDoctor));
    assertTrue(PatientVisibility.permits(Classification.VIP, Operation.LIST, assignedDoctor));
  }

  @Test
  void permits_export_requiresAuditedExportGrantAndSeparateRestrictedGrant() {
    var assignment = new Access(true, true, true, false, false, false);
    var exportOnly = new Access(true, true, true, false, true, false);
    var restrictedExport = new Access(true, true, true, false, true, true);

    assertFalse(PatientVisibility.permits(Classification.STANDARD, Operation.EXPORT, assignment));
    assertTrue(PatientVisibility.permits(Classification.STANDARD, Operation.EXPORT, exportOnly));
    assertFalse(PatientVisibility.permits(Classification.VIP, Operation.EXPORT, exportOnly));
    assertTrue(PatientVisibility.permits(Classification.VIP, Operation.EXPORT, restrictedExport));
  }

  @Test
  void permits_scopeUnconfirmed_deniesEveryOperation() {
    var accessOutsideScope = new Access(false, true, true, true, true, true);

    for (var operation : Operation.values()) {
      assertFalse(
          PatientVisibility.permits(Classification.STANDARD, operation, accessOutsideScope));
    }
  }
}
