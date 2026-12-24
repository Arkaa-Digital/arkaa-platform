package com.arkaa.order.adapter.in.events;

import com.arkaa.order.application.EncounterReferences;
import com.arkaa.platform.events.CloudEvents;
import org.springframework.kafka.annotation.KafkaListener;

/** Receives relayed encounter events; failures are retried, then kept on the dead-letter topic. */
public final class EncounterEventListener {
  private final EncounterReferences references;

  public EncounterEventListener(EncounterReferences references) {
    this.references = references;
  }

  @KafkaListener(
      id = "order-encounter-reference",
      groupId = "order-encounter-reference",
      topics = "${arkaa.reference-consumer.topic:encounter.events}")
  public void receive(String payload) {
    references.apply(CloudEvents.read(payload));
  }
}
