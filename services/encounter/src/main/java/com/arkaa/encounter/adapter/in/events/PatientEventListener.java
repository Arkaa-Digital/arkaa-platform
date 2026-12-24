package com.arkaa.encounter.adapter.in.events;

import com.arkaa.encounter.application.PatientReferences;
import com.arkaa.platform.events.CloudEvents;
import org.springframework.kafka.annotation.KafkaListener;

/** Receives relayed patient events; failures are retried, then kept on the dead-letter topic. */
public final class PatientEventListener {
  private final PatientReferences references;

  public PatientEventListener(PatientReferences references) {
    this.references = references;
  }

  @KafkaListener(
      id = "encounter-patient-reference",
      groupId = "encounter-patient-reference",
      topics = "${arkaa.reference-consumer.topic:patient.events}")
  public void receive(String payload) {
    references.apply(CloudEvents.read(payload));
  }
}
