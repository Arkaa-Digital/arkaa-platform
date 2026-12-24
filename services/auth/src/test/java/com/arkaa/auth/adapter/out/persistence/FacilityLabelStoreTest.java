package com.arkaa.auth.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.application.FacilityLabelEvents.LabelEvent;
import com.arkaa.auth.application.FacilityLabels.Label;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class FacilityLabelStoreTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void keepsTheNewestLabelOncePerEventAndNeverReactivates() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "auth_service");
    var admin = new JdbcTemplate(source);
    admin.execute("create role label_consumer login password 'synthetic'");
    admin.execute("grant usage on schema auth_service to label_consumer");
    admin.execute("grant select, insert, update on auth_service.facility_label to label_consumer");
    admin.execute("grant select, insert on auth_service.processed_event to label_consumer");

    var consumer = new PGSimpleDataSource();
    consumer.setURL(DATABASE.getJdbcUrl());
    consumer.setUser("label_consumer");
    consumer.setPassword("synthetic");
    var store = new FacilityLabelStore(consumer);
    var labels = new PermissionAccounts(consumer);

    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var start = Instant.parse("2026-12-24T10:00:00Z");
    var created = event(tenant, facility, "Demo Hospital", true, start);
    assertTrue(store.record(created));
    assertFalse(store.record(created));
    assertTrue(
        store.record(event(tenant, facility, "Demo Hospital Main", true, start.plusSeconds(60))));
    assertTrue(store.record(event(tenant, facility, "Old Name", true, start.plusSeconds(30))));
    assertEquals(
        Map.of(facility, new Label("Demo Hospital Main", true)),
        labels.labels(tenant, List.of(facility)));

    assertTrue(
        store.record(event(tenant, facility, "Demo Hospital Main", false, start.plusSeconds(90))));
    assertTrue(store.record(event(tenant, facility, "Reopened", true, start.plusSeconds(120))));
    assertEquals(
        Map.of(facility, new Label("Demo Hospital Main", false)),
        labels.labels(tenant, List.of(facility)));
    assertEquals(Map.of(), labels.labels(UUID.randomUUID(), List.of(facility)));

    var other = UUID.randomUUID();
    var older =
        new LabelEvent(
            UUID.randomUUID(), tenant, other, null, null, false, start, UUID.randomUUID());
    assertTrue(store.record(older));
    assertFalse(store.record(older));
    assertEquals(Map.of(), labels.labels(tenant, List.of(other)));
    store.close();
  }

  private static LabelEvent event(
      UUID tenant, UUID facility, String name, boolean active, Instant at) {
    return new LabelEvent(
        UUID.randomUUID(), tenant, facility, "DH", name, active, at, UUID.randomUUID());
  }
}
