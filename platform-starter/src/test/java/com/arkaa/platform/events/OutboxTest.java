package com.arkaa.platform.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.PostgresTestBase;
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
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.mock.MockProducerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class OutboxTest extends PostgresTestBase {
  @Test
  void rollsBackPublishesInOrderRetriesAndDeduplicates() {
    {
      var db =
          EventDatabase.migrate(
              POSTGRES.getJdbcUrl(),
              POSTGRES.getUsername(),
              POSTGRES.getPassword(),
              "eventtest_service");
      var sql = new JdbcTemplate(db);
      var manager = tenantManager(db);
      var tx = new TransactionTemplate(manager);
      var json = JsonMapper.builder().build();
      var outbox = new JdbcOutbox(sql, json, "eventtest_service");
      var processed = new ProcessedEvents(sql, "eventtest_service");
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
                              "eventtest_service",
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

  @Test
  void relayCanDeliverCommittedEventsWhileProducerIsOpen() throws Exception {
    var db =
        EventDatabase.migrate(
            POSTGRES.getJdbcUrl(),
            POSTGRES.getUsername(),
            POSTGRES.getPassword(),
            "concurrenttest_service");
    var sql = new JdbcTemplate(db);
    var tx = new TransactionTemplate(tenantManager(db));
    var outbox = new JdbcOutbox(sql, JsonMapper.builder().build(), "concurrenttest_service");
    var tenant = new TenantContext(UUID.randomUUID());
    var actor = UUID.randomUUID();
    var ready = new java.util.concurrent.CountDownLatch(1);
    var release = new java.util.concurrent.CountDownLatch(1);
    try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      PersistenceContext.run(
          tenant,
          actor,
          () ->
              tx.executeWithoutResult(
                  status -> outbox.publish(event(tenant.tenantId(), actor, "same-subject"))));
      var producer =
          executor.submit(() ->
              PersistenceContext.run(
                  tenant,
                  actor,
                  () ->
                      tx.executeWithoutResult(status -> {
                        outbox.publish(event(tenant.tenantId(), actor, "same-subject"));
                        ready.countDown();
                        try {
                          if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Producer was not released");
                          }
                        } catch (InterruptedException interrupted) {
                          Thread.currentThread().interrupt();
                          throw new IllegalStateException(interrupted);
                        }
                      })));
      try {
        org.junit.jupiter.api.Assertions.assertTrue(
            ready.await(5, java.util.concurrent.TimeUnit.SECONDS));
        PersistenceContext.run(
            tenant,
            actor,
            () ->
                tx.executeWithoutResult(status -> {
                  assertEquals(1, outbox.relay(10, (subject, payload) -> {}));
                  sql.execute("SET LOCAL enable_seqscan = off");
                  var plan =
                      sql.queryForList(
                          """
                          EXPLAIN SELECT event_id, subject, payload FROM concurrenttest_service.outbox_event
                          WHERE tenant_id = ? AND published_at IS NULL ORDER BY sequence_id LIMIT 10
                          """,
                          String.class,
                          tenant.tenantId());
                  org.junit.jupiter.api.Assertions.assertTrue(
                      plan.stream()
                          .anyMatch(line ->
                              line.contains("ix_outbox_event__tenant_id_sequence_id__pending")));
                }));
      } finally {
        release.countDown();
      }
      producer.get(5, java.util.concurrent.TimeUnit.SECONDS);
      PersistenceContext.run(
          new TenantContext(UUID.randomUUID()),
          actor,
          () ->
              tx.executeWithoutResult(status -> {
                assertEquals(
                    0,
                    sql.queryForObject(
                        "SELECT count(*) FROM concurrenttest_service.outbox_event", Integer.class));
                assertEquals(0, outbox.relay(10, (subject, payload) -> {}));
              }));
    }
  }

  @Test
  void consumerDeduplicationIsScopedToTenant() {
    var db =
        EventDatabase.migrate(
            POSTGRES.getJdbcUrl(),
            POSTGRES.getUsername(),
            POSTGRES.getPassword(),
            "consumertest_service");
    var sql = new JdbcTemplate(db);
    var tx = new TransactionTemplate(tenantManager(db));
    var processed = new ProcessedEvents(sql, "consumertest_service");
    var actor = UUID.randomUUID();
    var eventId = UUID.randomUUID();
    var delivered = new AtomicInteger();
    for (int i = 0; i < 2; i++) {
      PersistenceContext.run(
          new TenantContext(UUID.randomUUID()),
          actor,
          () ->
              tx.executeWithoutResult(status -> {
                assertEquals(
                    0,
                    sql.queryForObject(
                        "SELECT count(*) FROM consumertest_service.processed_event",
                        Integer.class));
                processed.consumeOnce("demo", eventId, delivered::incrementAndGet);
                processed.consumeOnce("demo", eventId, delivered::incrementAndGet);
              }));
    }
    assertEquals(2, delivered.get());
  }

  @Test
  void rejectsInvalidEnvelopeMetadata() {
    var id = UUID.randomUUID();
    var source = URI.create("urn:arkaa:demo");
    var now = Instant.now();
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new EventEnvelope(
                id, source, "demo.invalid", now, id, id, id, "trace", "subject", Map.of()));
    assertThrows(
        IllegalArgumentException.class,
        () -> new EventEnvelope(id, source, null, now, id, id, id, "trace", "subject", Map.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new EventEnvelope(
                id, source, "demo.item.created.v1", now, id, id, id, null, "subject", Map.of()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new EventEnvelope(
                id, source, "demo.item.created.v1", now, id, id, id, "trace", null, Map.of()));
  }

  static JdbcTransactionManager tenantManager(javax.sql.DataSource db) {
    return new JdbcTransactionManager(db) {
      @Override
      protected void prepareTransactionalConnection(
          java.sql.Connection connection,
          org.springframework.transaction.TransactionDefinition definition)
          throws java.sql.SQLException {
        super.prepareTransactionalConnection(connection, definition);
        try (var statement =
            connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
          statement.setString(1, PersistenceContext.require().tenant().tenantId().toString());
          statement.execute();
        }
      }
    };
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
