package com.arkaa.platform.events;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

public final class KafkaEventRelay {
  private final JdbcOutbox outbox;
  private final TransactionTemplate transactions;
  private final KafkaTemplate<String, String> kafka;
  private final String topic;

  KafkaEventRelay(
      JdbcOutbox outbox,
      PlatformTransactionManager manager,
      KafkaTemplate<String, String> kafka,
      String topic) {
    this.outbox = outbox;
    transactions = new TransactionTemplate(manager);
    this.kafka = kafka;
    this.topic = topic;
  }

  /** Runs one batch for the caller's bound persistence context. */
  public int relayBatch(int limit) {
    return transactions.execute(status -> outbox.relay(limit, this::send));
  }

  private void send(String subject, String payload) {
    var record = new ProducerRecord<>(topic, subject, payload);
    record
        .headers()
        .add("content-type", "application/cloudevents+json".getBytes(StandardCharsets.UTF_8));
    try {
      kafka.send(record).get(5, TimeUnit.SECONDS);
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Event relay interrupted", failure);
    } catch (TimeoutException failure) {
      throw new IllegalStateException("Timed out awaiting event acknowledgement", failure);
    } catch (ExecutionException failure) {
      throw new IllegalStateException("Event delivery failed", failure.getCause());
    }
  }

  @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
  @Profile("distributed")
  static class Configuration {
    @Bean
    JdbcOutbox eventPublisher(JdbcTemplate jdbc, @Value("${arkaa.events.schema}") String schema) {
      return new JdbcOutbox(jdbc, JsonMapper.builder().build(), schema);
    }

    @Bean
    KafkaEventRelay kafkaEventRelay(
        JdbcOutbox outbox,
        PlatformTransactionManager manager,
        KafkaTemplate<String, String> kafka,
        @Value("${arkaa.events.topic}") String topic) {
      return new KafkaEventRelay(outbox, manager, kafka, topic);
    }
  }
}
