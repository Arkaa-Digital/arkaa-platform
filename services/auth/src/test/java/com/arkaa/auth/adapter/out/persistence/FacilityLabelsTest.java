package com.arkaa.auth.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.auth.application.FacilityLabels.Label;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class FacilityLabelsTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void readsLabelsOfTheRequestedFacilitiesWithinTheTenantOnly() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "auth_service");

    var admin = new JdbcTemplate(source);
    admin.execute("create role auth_labels login password 'synthetic'");
    admin.execute("grant usage on schema auth_service to auth_labels");
    admin.execute("grant select on all tables in schema auth_service to auth_labels");

    var tenant = UUID.randomUUID();
    var otherTenant = UUID.randomUUID();
    var hospital = UUID.randomUUID();
    var clinic = UUID.randomUUID();
    var closed = UUID.randomUUID();
    var foreign = UUID.randomUUID();
    label(admin, tenant, hospital, "DH", "Demo Hospital", true);
    label(admin, tenant, clinic, "DC", "Demo Clinic", true);
    label(admin, tenant, closed, "OLD", "Closed Wing", false);
    label(admin, otherTenant, foreign, "XH", "Other Hospital", true);

    var runtime = new PGSimpleDataSource();
    runtime.setURL(DATABASE.getJdbcUrl());
    runtime.setUser("auth_labels");
    runtime.setPassword("synthetic");
    var labels = new PermissionAccounts(runtime);

    assertEquals(
        Map.of(
            hospital, new Label("Demo Hospital", true),
            closed, new Label("Closed Wing", false)),
        labels.labels(tenant, List.of(hospital, closed, foreign, UUID.randomUUID())));
    assertEquals(Map.of(), labels.labels(otherTenant, List.of(hospital, clinic)));
    assertEquals(Map.of(), labels.labels(tenant, List.of()));
    assertThrows(
        DataIntegrityViolationException.class,
        () -> label(admin, tenant, UUID.randomUUID(), "BL", "  ", true));
  }

  private static void label(
      JdbcTemplate jdbc, UUID tenant, UUID facility, String code, String name, boolean active) {
    var actor = UUID.randomUUID();
    jdbc.update(
        """
        insert into auth_service.facility_label
          (id, tenant_id, facility_id, code, name, active, source_event_at, created_by, updated_by)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        facility,
        tenant,
        facility,
        code,
        name,
        active,
        java.sql.Timestamp.from(Instant.now()),
        actor,
        actor);
  }
}
