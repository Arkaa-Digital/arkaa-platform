package com.arkaa.document;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.KafkaTemplate;

class FacilityTemplateConsumerConfigurationTest {
  @Test
  void runsOnlyInTheDistributedRuntimeWithItsOwnDatabaseRole() {
    var type = FacilityTemplateConsumerConfiguration.class;
    assertArrayEquals(new String[] {"distributed"}, type.getAnnotation(Profile.class).value());
    var condition = type.getAnnotation(ConditionalOnProperty.class);
    assertEquals("arkaa.document-facility-template-consumer.datasource", condition.prefix());
    assertArrayEquals(new String[] {"url"}, condition.name());
  }

  @Test
  @SuppressWarnings("unchecked")
  void malformedEventsGoStraightToTheDeadLetterTopic() {
    var handler =
        new FacilityTemplateConsumerConfiguration()
            .documentFacilityEventErrorHandler(mock(KafkaTemplate.class));
    // false: classified as not retryable, so the recoverer publishes to the dead-letter topic.
    assertFalse(handler.removeClassification(IllegalArgumentException.class));
    assertFalse(handler.removeClassification(NullPointerException.class));
    // Other failures (for example the database being unavailable) keep the default: retried.
    assertNull(handler.removeClassification(IllegalStateException.class));
  }

  @Test
  void retriesAreBoundedBeforeDeadLettering() {
    var backOff = FacilityTemplateConsumerConfiguration.backOff();
    assertEquals(1_000, backOff.getInitialInterval());
    assertEquals(2.0, backOff.getMultiplier());
    assertEquals(60_000, backOff.getMaxInterval());
    assertEquals(600_000, backOff.getMaxElapsedTime());
  }
}
