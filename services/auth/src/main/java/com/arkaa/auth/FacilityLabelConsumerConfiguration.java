package com.arkaa.auth;

import com.arkaa.auth.adapter.in.events.FacilityEventListener;
import com.arkaa.auth.adapter.out.persistence.FacilityLabelStore;
import com.arkaa.auth.application.FacilityLabelEvents;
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
 * Facility event consumer. It runs only in distributed runtimes that configure its own database
 * credentials ({@code arkaa.facility-label-consumer.datasource.*}), a role that may write only the
 * facility label and inbox tables.
 */
@Configuration(proxyBeanMethods = false)
@Profile("distributed")
@ConditionalOnProperty(prefix = "arkaa.facility-label-consumer.datasource", name = "url")
public class FacilityLabelConsumerConfiguration {
  @Bean
  FacilityLabelStore facilityLabelStore(
      @Value("${arkaa.facility-label-consumer.datasource.url}") String url,
      @Value("${arkaa.facility-label-consumer.datasource.username}") String username,
      @Value("${arkaa.facility-label-consumer.datasource.password}") String password) {
    return new FacilityLabelStore(url, username, password);
  }

  @Bean
  FacilityEventListener facilityEventListener(FacilityLabelStore store) {
    return new FacilityEventListener(new FacilityLabelEvents(store));
  }

  @Bean
  DefaultErrorHandler facilityEventErrorHandler(KafkaTemplate<String, String> kafka) {
    var backOff = new ExponentialBackOff(1_000, 2);
    backOff.setMaxInterval(60_000);
    backOff.setMaxElapsedTime(600_000);
    var handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff);
    handler.addNotRetryableExceptions(IllegalArgumentException.class, NullPointerException.class);
    return handler;
  }
}
