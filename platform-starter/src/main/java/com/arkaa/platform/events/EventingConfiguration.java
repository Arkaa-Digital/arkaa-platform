package com.arkaa.platform.events;

import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventPublicationRegistry;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Import({EventingConfiguration.Packed.class, KafkaEventRelay.Configuration.class})
public class EventingConfiguration {
  @Bean
  ProcessedEvents processedEvents(
      JdbcTemplate jdbc, @Value("${arkaa.events.schema}") String schema) {
    return new ProcessedEvents(jdbc, schema);
  }

  @Bean
  EventMaintenance eventMaintenance(
      JdbcTemplate jdbc,
      PlatformTransactionManager manager,
      ObjectProvider<EventMaintenance.TenantSource> tenants,
      ObjectProvider<KafkaEventRelay> relay,
      @Value("${arkaa.events.schema}") String schema,
      @Value("${arkaa.events.retention:PT0S}") String retention) {
    return new EventMaintenance(jdbc, manager, tenants, relay, schema, Duration.parse(retention));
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
