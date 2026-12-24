package com.arkaa.encounter;

import com.arkaa.encounter.adapter.in.events.PatientEventListener;
import com.arkaa.encounter.adapter.out.persistence.PatientReferenceStore;
import com.arkaa.encounter.application.PatientReferences;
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
 * Patient event consumer. It runs only in distributed runtimes that configure its own database
 * credentials ({@code arkaa.reference-consumer.datasource.*}), a role that may write only the
 * patient reference and inbox tables.
 */
@Configuration(proxyBeanMethods = false)
@Profile("distributed")
@ConditionalOnProperty(prefix = "arkaa.reference-consumer.datasource", name = "url")
public class PatientReferenceConsumerConfiguration {
  @Bean
  PatientReferenceStore patientReferenceStore(
      @Value("${arkaa.reference-consumer.datasource.url}") String url,
      @Value("${arkaa.reference-consumer.datasource.username}") String username,
      @Value("${arkaa.reference-consumer.datasource.password}") String password) {
    var config = new HikariConfig();
    config.setPoolName("patient-reference");
    config.setJdbcUrl(url);
    config.setUsername(username);
    config.setPassword(password);
    config.setMaximumPoolSize(2);
    return new PatientReferenceStore(new HikariDataSource(config));
  }

  @Bean
  PatientEventListener patientEventListener(PatientReferenceStore store) {
    return new PatientEventListener(new PatientReferences(store));
  }

  @Bean
  DefaultErrorHandler patientEventErrorHandler(KafkaTemplate<String, String> kafka) {
    var backOff = new ExponentialBackOff(1_000, 2);
    backOff.setMaxInterval(60_000);
    backOff.setMaxElapsedTime(600_000);
    var handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff);
    handler.addNotRetryableExceptions(IllegalArgumentException.class);
    return handler;
  }
}
