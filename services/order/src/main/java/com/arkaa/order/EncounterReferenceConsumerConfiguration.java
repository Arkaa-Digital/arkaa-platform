package com.arkaa.order;

import com.arkaa.order.adapter.in.events.EncounterEventListener;
import com.arkaa.order.adapter.out.persistence.EncounterReferenceStore;
import com.arkaa.order.application.EncounterReferences;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Encounter event consumer. It runs only in distributed runtimes that configure its own database
 * credentials ({@code arkaa.reference-consumer.datasource.*}), a role that may write only the
 * encounter reference and inbox tables.
 */
@Configuration(proxyBeanMethods = false)
@Profile("distributed")
@ConditionalOnProperty(prefix = "arkaa.reference-consumer.datasource", name = "url")
public class EncounterReferenceConsumerConfiguration {
  @Bean
  EncounterReferenceStore encounterReferenceStore(
      @Value("${arkaa.reference-consumer.datasource.url}") String url,
      @Value("${arkaa.reference-consumer.datasource.username}") String username,
      @Value("${arkaa.reference-consumer.datasource.password}") String password) {
    var config = new HikariConfig();
    config.setPoolName("encounter-reference");
    config.setJdbcUrl(url);
    config.setUsername(username);
    config.setPassword(password);
    config.setMaximumPoolSize(2);
    return new EncounterReferenceStore(new HikariDataSource(config));
  }

  @Bean
  EncounterEventListener encounterEventListener(EncounterReferenceStore store) {
    return new EncounterEventListener(new EncounterReferences(store));
  }

  @Bean
  DefaultErrorHandler encounterEventErrorHandler(KafkaTemplate<String, String> kafka) {
    var backOff = new ExponentialBackOff(1_000, 2);
    backOff.setMaxInterval(60_000);
    backOff.setMaxElapsedTime(600_000);
    var handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff);
    handler.addNotRetryableExceptions(IllegalArgumentException.class);
    return handler;
  }
}
