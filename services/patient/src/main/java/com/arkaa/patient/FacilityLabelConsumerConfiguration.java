package com.arkaa.patient;

import com.arkaa.patient.adapter.in.events.FacilityEventListener;
import com.arkaa.patient.adapter.out.persistence.FacilityLabelStore;
import com.arkaa.patient.application.FacilityLabelEvents;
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
 * PAT-101 facility event consumer. It runs only in distributed runtimes that configure its own
 * database credentials ({@code arkaa.patient-facility-label-consumer.datasource.*}), a role that
 * may write only the facility label and inbox tables.
 */
@Configuration(proxyBeanMethods = false)
@Profile("distributed")
@ConditionalOnProperty(prefix = "arkaa.patient-facility-label-consumer.datasource", name = "url")
public class FacilityLabelConsumerConfiguration {
  @Bean
  FacilityLabelStore facilityLabelStore(
      @Value("${arkaa.patient-facility-label-consumer.datasource.url}") String url,
      @Value("${arkaa.patient-facility-label-consumer.datasource.username}") String username,
      @Value("${arkaa.patient-facility-label-consumer.datasource.password}") String password) {
    return new FacilityLabelStore(url, username, password);
  }

  @Bean
  FacilityEventListener facilityEventListener(FacilityLabelStore store) {
    return new FacilityEventListener(new FacilityLabelEvents(store));
  }

  @Bean
  DefaultErrorHandler patientFacilityEventErrorHandler(KafkaTemplate<String, String> kafka) {
    var backOff = new ExponentialBackOff(1_000, 2);
    backOff.setMaxInterval(60_000);
    backOff.setMaxElapsedTime(600_000);
    var handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff);
    handler.addNotRetryableExceptions(IllegalArgumentException.class, NullPointerException.class);
    return handler;
  }
}
