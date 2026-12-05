package com.arkaa.platform.events;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventPublicationRegistry;

@Configuration(proxyBeanMethods = false)
@Import({EventingConfiguration.Packed.class, KafkaEventRelay.Configuration.class})
public class EventingConfiguration {
  @Bean
  ProcessedEvents processedEvents(
      JdbcTemplate jdbc, @Value("${arkaa.events.schema}") String schema) {
    return new ProcessedEvents(jdbc, schema);
  }

  @Configuration(proxyBeanMethods = false)
  @Profile("!distributed")
  static class Packed {
    @Bean
    EventPublisher eventPublisher(
        ApplicationEventPublisher publisher, EventPublicationRegistry registry) {
      return event -> {
        EventTransactions.require(event);
        publisher.publishEvent(event);
      };
    }
  }
}
