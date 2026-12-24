package com.arkaa.patient.domain;

/** Determines whether a validated import row can enter registration. */
public final class PatientImportPolicy {
  public enum Result {
    DENIED,
    MANUAL_REGISTRATION,
    REGISTER_WITH_UNKNOWN_DISCLOSURE
  }

  /** Evidence verified by the service before registration. */
  public record Evidence(
      boolean configuredPipelineActor,
      boolean selectedFacility,
      boolean importGranted,
      boolean numberAllocatedForFacility,
      boolean normalizedAndComplete,
      boolean adultConfirmed,
      boolean duplicateCheckClear) {}

  private PatientImportPolicy() {}

  public static Result evaluate(Evidence evidence) {
    if (!evidence.configuredPipelineActor()
        || !evidence.selectedFacility()
        || !evidence.importGranted()) {
      return Result.DENIED;
    }
    if (!evidence.numberAllocatedForFacility()
        || !evidence.normalizedAndComplete()
        || !evidence.adultConfirmed()
        || !evidence.duplicateCheckClear()) {
      return Result.MANUAL_REGISTRATION;
    }
    return Result.REGISTER_WITH_UNKNOWN_DISCLOSURE;
  }
}
