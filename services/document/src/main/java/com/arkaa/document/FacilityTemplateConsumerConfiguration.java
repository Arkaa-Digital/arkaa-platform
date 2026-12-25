package com.arkaa.document;

import com.arkaa.document.adapter.FacilityTemplateStore;
import com.arkaa.document.adapter.events.FacilityEventListener;
import com.arkaa.document.application.FacilityTemplateEvents;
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
 * CORE-046 facility event consumer. It runs only in distributed runtimes that configure its own
 * database credentials ({@code arkaa.document-facility-template-consumer.datasource.*}), the {@code
 * document_service_reference} role, which may only read and insert templates and the inbox.
 */
@Configuration(proxyBeanMethods = false)
@Profile("distributed")
@ConditionalOnProperty(
    prefix = "arkaa.document-facility-template-consumer.datasource",
    name = "url")
public class FacilityTemplateConsumerConfiguration {
  @Bean
  FacilityTemplateStore facilityTemplateStore(
      @Value("${arkaa.document-facility-template-consumer.datasource.url}") String url,
      @Value("${arkaa.document-facility-template-consumer.datasource.username}") String username,
      @Value("${arkaa.document-facility-template-consumer.datasource.password}") String password) {
    return new FacilityTemplateStore(url, username, password);
  }

  @Bean
  FacilityEventListener documentFacilityEventListener(FacilityTemplateStore store) {
    return new FacilityEventListener(new FacilityTemplateEvents(store));
  }

  @Bean
  DefaultErrorHandler documentFacilityEventErrorHandler(KafkaTemplate<String, String> kafka) {
    var handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff());
    handler.addNotRetryableExceptions(IllegalArgumentException.class, NullPointerException.class);
    return handler;
  }

  /** Retries from 1 s, doubling up to 60 s apart, for at most 10 minutes, then dead-letters. */
  static ExponentialBackOff backOff() {
    var backOff = new ExponentialBackOff(1_000, 2);
    backOff.setMaxInterval(60_000);
    backOff.setMaxElapsedTime(600_000);
    return backOff;
  }
}
