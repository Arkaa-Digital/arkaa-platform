package com.arkaa.auth.adapter.in.events;

import com.arkaa.auth.application.FacilityLabelEvents;
import com.arkaa.platform.events.CloudEvents;
import org.springframework.kafka.annotation.KafkaListener;

/** Receives relayed facility events; failures are retried, then kept on the dead-letter topic. */
public final class FacilityEventListener {
  private final FacilityLabelEvents labels;

  public FacilityEventListener(FacilityLabelEvents labels) {
    this.labels = labels;
  }

  @KafkaListener(
      id = "auth-facility-label",
      groupId = "auth-facility-label",
      topics = "${arkaa.facility-label-consumer.topic:organisation.events}")
  public void receive(String payload) {
    labels.apply(CloudEvents.read(payload));
  }
}
