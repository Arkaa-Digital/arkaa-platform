package com.arkaa.encounter.application;

import com.arkaa.encounter.domain.PatientReferenceStatus;
import java.util.UUID;

/** Writes the read-only patient reference table on behalf of the patient event consumer. */
public interface PatientReferenceRepository {
  /**
   * Records the patient status carried by one event, once per event id, in one transaction.
   *
   * @return false when the event was already applied
   */
  boolean record(PatientEvent event);

  /** One patient event reduced to the identifiers this service keeps. */
  record PatientEvent(
      UUID eventId,
      UUID tenantId,
      UUID facilityId,
      UUID patientId,
      PatientReferenceStatus status,
      UUID actorId) {}
}
