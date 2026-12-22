package com.arkaa.patient.domain;

/** Applies a single disclosure policy before selecting patients for a registration operation. */
public final class PatientVisibility {
  public enum Classification {
    STANDARD,
    RESTRICTED,
    VIP
  }

  public enum Operation {
    LIST,
    DUPLICATE_CHECK,
    EXPORT
  }

  /** Evidence verified by the server for this caller, patient and request scope. */
  public record Access(
      boolean withinScope,
      boolean doctor,
      boolean activeCareAssignment,
      boolean currentAuditedEmergencyAccess,
      boolean auditedExportGrant,
      boolean restrictedExportGrant) {}

  private PatientVisibility() {}

  public static boolean permits(Classification patient, Operation operation, Access access) {
    if (!access.withinScope() || operation == Operation.EXPORT && !access.auditedExportGrant()) {
      return false;
    }
    if (patient == Classification.STANDARD) {
      return true;
    }
    if (patient == Classification.VIP && !access.doctor()) {
      return false;
    }
    return (access.activeCareAssignment() || access.currentAuditedEmergencyAccess())
        && (operation != Operation.EXPORT || access.restrictedExportGrant());
  }
}
