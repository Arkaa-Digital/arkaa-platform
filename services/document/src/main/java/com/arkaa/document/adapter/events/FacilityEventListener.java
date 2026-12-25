package com.arkaa.document.adapter.events;

import com.arkaa.document.application.FacilityTemplateEvents;
import com.arkaa.platform.events.CloudEvents;
import org.springframework.kafka.annotation.KafkaListener;

/** Receives relayed facility events; failures are retried, then kept on the dead-letter topic. */
public final class FacilityEventListener {
  private final FacilityTemplateEvents templates;

  public FacilityEventListener(FacilityTemplateEvents templates) {
    this.templates = templates;
  }

  @KafkaListener(
      id = "document-facility-template",
      groupId = "document-facility-template",
      topics = "${arkaa.document-facility-template-consumer.topic:organisation.events}")
  public void receive(String payload) {
    templates.apply(CloudEvents.read(payload));
  }
}
