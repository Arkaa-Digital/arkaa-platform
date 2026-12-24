package com.arkaa.patient.domain;

/** Applies the registration disclosure policy before scoring, paging or exporting patients. */
public final class PatientVisibility {
  public enum Classification {
    UNKNOWN,
    STANDARD,
    RESTRICTED
  }

  public enum Operation {
    LIST,
    DUPLICATE_CHECK,
    EXPORT
  }

  /** Scope and permission evidence verified by the server for this request. */
  public record Access(
      boolean inSelectedFacility, boolean disclosureGranted, boolean exportGranted) {}

  private PatientVisibility() {}

  public static boolean permits(
      Classification classification,
      boolean vip,
      boolean medicoLegal,
      boolean unknownPatient,
      Operation operation,
      Access access) {
    return classification == Classification.STANDARD
        && !vip
        && !medicoLegal
        && !unknownPatient
        && access.inSelectedFacility()
        && access.disclosureGranted()
        && (operation == Operation.LIST
            || operation == Operation.DUPLICATE_CHECK
            || operation == Operation.EXPORT && access.exportGranted());
  }
}
