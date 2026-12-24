package com.arkaa.encounter.application;

import com.arkaa.encounter.application.PatientReferenceRepository.PatientEvent;
import com.arkaa.encounter.domain.PatientReferenceStatus;
import com.arkaa.platform.events.CloudEvents;
import com.arkaa.platform.events.EventEnvelope;
import java.util.Map;
import java.util.UUID;

/** Keeps the patient reference table from patient events. */
public final class PatientReferences {
  /** Inbox consumer name; the inbox is keyed by consumer and event id. */
  public static final String CONSUMER = "encounter.patient-reference";

  private static final Map<String, PatientReferenceStatus> STATUS =
      Map.of(
          "pat.patient.registered.v1", PatientReferenceStatus.ACTIVE,
          "pat.patient.deactivated.v1", PatientReferenceStatus.INACTIVE,
          "pat.patient.deceased.v1", PatientReferenceStatus.DECEASED,
          "pat.patient.merged.v1", PatientReferenceStatus.MERGED);

  private final PatientReferenceRepository records;

  public PatientReferences(PatientReferenceRepository records) {
    this.records = records;
  }

  /**
   * Applies one event. Other event types are ignored.
   *
   * @return true when the event changed nothing before and was recorded now
   * @throws IllegalArgumentException when the event does not name the patient it is about
   */
  public boolean apply(EventEnvelope event) {
    var status = STATUS.get(event.type());
    if (status == null) {
      return false;
    }
    UUID patient = CloudEvents.dataId(event, "patientId");
    if (!patient.toString().equals(event.subject())) {
      throw new IllegalArgumentException("Event subject does not match the patient");
    }
    return records.record(
        new PatientEvent(
            event.eventId(),
            event.tenantId(),
            event.facilityId(),
            patient,
            status,
            event.actorId()));
  }
}
