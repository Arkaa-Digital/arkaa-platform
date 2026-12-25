package com.arkaa.document;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;

class FacilityTemplateConsumerConfigurationTest {
  @Test
  void runsOnlyInTheDistributedRuntimeWithItsOwnDatabaseRole() {
    var type = FacilityTemplateConsumerConfiguration.class;
    assertArrayEquals(new String[] {"distributed"}, type.getAnnotation(Profile.class).value());
    var condition = type.getAnnotation(ConditionalOnProperty.class);
    assertEquals("arkaa.document-facility-template-consumer.datasource", condition.prefix());
    assertArrayEquals(new String[] {"url"}, condition.name());
  }
}
