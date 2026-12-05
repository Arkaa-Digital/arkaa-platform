package com.arkaa.platform.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.PostgresTestBase;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.mock.MockProducerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class OutboxTest extends PostgresTestBase {
  @Test
  void rollsBackPublishesInOrderRetriesAndDeduplicates() {
    try (var db =
        new SingleConnectionDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(), true)) {
      ServiceMigrations.migrate(db, "eventtestservice");
      var sql = new JdbcTemplate(db);
      var manager = new JdbcTransactionManager(db);
      var tx = new TransactionTemplate(manager);
      var json = JsonMapper.builder().build();
      var outbox = new JdbcOutbox(sql, json, "eventtestservice");
      var processed = new ProcessedEvents(sql, "eventtestservice");
      var tenant = UUID.randomUUID();
      var actor = UUID.randomUUID();
      var subject = UUID.randomUUID().toString();
      var first = event(tenant, actor, subject);
      var second = event(tenant, actor, subject);
      var published = new ArrayList<UUID>();
      var deliveries = new AtomicInteger();
      PersistenceContext.run(
          new TenantContext(tenant),
          actor,
          () -> {
            assertThrows(IllegalStateException.class, () -> outbox.publish(first));
            tx.executeWithoutResult(status -> {
              outbox.publish(event(tenant, actor, subject));
              status.setRollbackOnly();
            });
            tx.executeWithoutResult(status -> {
              outbox.publish(first);
              outbox.publish(second);
            });
            var producers = new ArrayList<MockProducer<String, String>>();
            try (var distributed = new AnnotationConfigApplicationContext()) {
              distributed.getEnvironment().setActiveProfiles("distributed");
              distributed
                  .getEnvironment()
                  .getPropertySources()
                  .addFirst(
                      new MapPropertySource(
                          "outbox-test",
                          Map.of(
                              "arkaa.events.schema",
                              "eventtestservice",
                              "arkaa.events.topic",
                              "events")));
              distributed.registerBean(JdbcTemplate.class, () -> sql);
              distributed.registerBean(PlatformTransactionManager.class, () -> manager);
              distributed.registerBean(
                  "kafkaTemplate",
                  KafkaTemplate.class,
                  () ->
                      new KafkaTemplate<>(
                          new MockProducerFactory<>(() -> {
                            var producer =
                                new MockProducer<>(
                                    true, null, new StringSerializer(), new StringSerializer());
                            if (producers.isEmpty()) {
                              producer.sendException =
                                  new IllegalStateException("No broker acknowledgement");
                            }
                            producers.add(producer);
                            return producer;
                          })));
              distributed.register(EventingConfiguration.class);
              distributed.refresh();
              var relay = distributed.getBean(KafkaEventRelay.class);
              assertThrows(RuntimeException.class, () -> relay.relayBatch(10));
              assertEquals(2, relay.relayBatch(10));
              assertEquals(0, relay.relayBatch(10));
            }
            for (var record :
                producers.stream().flatMap(producer -> producer.history().stream()).toList()) {
              assertEquals(subject, record.key());
              assertEquals("events", record.topic());
              var wire = json.readTree(record.value());
              assertEquals("1.0", wire.get("specversion").asText());
              assertEquals(wire.get("data").get("eventId"), wire.get("id"));
              published.add(UUID.fromString(wire.get("id").asText()));
            }
            tx.executeWithoutResult(status -> {
              processed.consumeOnce("demo", first.eventId(), deliveries::incrementAndGet);
              processed.consumeOnce("demo", first.eventId(), deliveries::incrementAndGet);
            });
          });
      assertEquals(List.of(first.eventId(), second.eventId()), published);
      assertEquals(1, deliveries.get());
    }
  }

  static EventEnvelope event(UUID tenant, UUID actor, String subject) {
    return new EventEnvelope(
        new UuidV7().generate(),
        URI.create("urn:arkaa:demo"),
        "demo.item.created.v1",
        Instant.now(),
        tenant,
        UUID.randomUUID(),
        actor,
        "synthetic-trace",
        subject,
        Map.of("test", true));
  }
}
