package com.arkaa.order.application;

import com.arkaa.order.domain.EncounterReferenceStatus;
import java.util.UUID;

/** Writes the read-only encounter reference table on behalf of the encounter event consumer. */
public interface EncounterReferenceRepository {
  /**
   * Records the encounter status carried by one event, once per event id, in one transaction.
   *
   * @return false when the event was already applied
   */
  boolean record(EncounterEvent event);

  /** One encounter event reduced to the identifiers this service keeps. */
  record EncounterEvent(
      UUID eventId,
      UUID tenantId,
      UUID facilityId,
      UUID encounterId,
      UUID patientId,
      EncounterReferenceStatus status,
      UUID actorId) {}
}
