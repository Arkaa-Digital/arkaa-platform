package com.arkaa.order.application;

import com.arkaa.order.application.EncounterReferenceRepository.EncounterEvent;
import com.arkaa.order.domain.EncounterReferenceStatus;
import com.arkaa.platform.events.CloudEvents;
import com.arkaa.platform.events.EventEnvelope;
import java.util.Map;
import java.util.UUID;

/** Keeps the encounter reference table from encounter started and finished events. */
public final class EncounterReferences {
  /** Inbox consumer name; the inbox is keyed by consumer and event id. */
  public static final String CONSUMER = "order.encounter-reference";

  private static final Map<String, EncounterReferenceStatus> STATUS =
      Map.of(
          "enc.encounter.started.v1", EncounterReferenceStatus.OPEN,
          "enc.encounter.finished.v1", EncounterReferenceStatus.FINISHED);

  private final EncounterReferenceRepository records;

  public EncounterReferences(EncounterReferenceRepository records) {
    this.records = records;
  }

  /**
   * Applies one event. Other event types on the topic, such as audit events, are ignored.
   *
   * @return true when the event was not applied before and was recorded now
   * @throws IllegalArgumentException when the event does not name its encounter and patient
   */
  public boolean apply(EventEnvelope event) {
    var status = STATUS.get(event.type());
    if (status == null) {
      return false;
    }
    UUID encounter = CloudEvents.dataId(event, "encounterId");
    UUID patient = CloudEvents.dataId(event, "patientId");
    if (!encounter.toString().equals(event.subject())) {
      throw new IllegalArgumentException("Event subject does not match the encounter");
    }
    return records.record(
        new EncounterEvent(
            event.eventId(),
            event.tenantId(),
            event.facilityId(),
            encounter,
            patient,
            status,
            event.actorId()));
  }
}
