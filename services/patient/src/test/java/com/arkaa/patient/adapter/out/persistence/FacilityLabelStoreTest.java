package com.arkaa.patient.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.application.FacilityLabelEvents.LabelEvent;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class FacilityLabelStoreTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void keepsTheNewestActiveNameOncePerEventAndHidesDeactivatedFacilities() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    var admin = new JdbcTemplate(source);
    admin.execute("create role patient_service_app nologin");
    admin.execute("create role patient_service_owner superuser nologin");
    ServiceMigrations.migrate(source, "patient_service");
    admin.execute("create role patient_label_consumer login password 'synthetic'");
    admin.execute("grant usage on schema patient_service to patient_label_consumer");
    admin.execute(
        "grant select, insert, update on patient_service.facility_label to patient_label_consumer");
    admin.execute(
        "grant select, insert on patient_service.processed_event to patient_label_consumer");

    var consumer = new PGSimpleDataSource();
    consumer.setURL(DATABASE.getJdbcUrl());
    consumer.setUser("patient_label_consumer");
    consumer.setPassword("synthetic");
    var store = new FacilityLabelStore(consumer);

    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var start = Instant.parse("2026-12-24T10:00:00Z");
    var created = event(tenant, facility, "Demo Hospital", true, start);
    assertTrue(store.record(created));
    assertFalse(store.record(created));
    assertTrue(
        store.record(event(tenant, facility, "Demo Hospital Main", true, start.plusSeconds(60))));
    assertTrue(store.record(event(tenant, facility, "Old Name", true, start.plusSeconds(30))));
    assertEquals(Optional.of("Demo Hospital Main"), name(tenant, tenant, facility));
    assertEquals(Optional.empty(), name(UUID.randomUUID(), tenant, facility));

    assertTrue(
        store.record(event(tenant, facility, "Demo Hospital Main", false, start.plusSeconds(90))));
    assertTrue(store.record(event(tenant, facility, "Reopened", true, start.plusSeconds(120))));
    assertEquals(Optional.empty(), name(tenant, tenant, facility));

    var other = UUID.randomUUID();
    var older =
        new LabelEvent(
            UUID.randomUUID(), tenant, other, null, null, false, start, UUID.randomUUID());
    assertTrue(store.record(older));
    assertFalse(store.record(older));
    assertEquals(Optional.empty(), name(tenant, tenant, other));
    store.close();
  }

  private static Optional<String> name(UUID session, UUID tenant, UUID facility) {
    var reader =
        new SingleConnectionDataSource(
            DATABASE.getJdbcUrl(), "patient_label_consumer", "synthetic", true);
    try {
      new JdbcTemplate(reader)
          .queryForObject(
              "SELECT pg_catalog.set_config('app.tenant_id', ?, false)",
              String.class,
              session.toString());
      return new FacilityNames(JdbcClient.create(reader)).name(tenant, facility);
    } finally {
      reader.destroy();
    }
  }

  private static LabelEvent event(
      UUID tenant, UUID facility, String name, boolean active, Instant at) {
    return new LabelEvent(
        UUID.randomUUID(), tenant, facility, "DH", name, active, at, UUID.randomUUID());
  }
}
