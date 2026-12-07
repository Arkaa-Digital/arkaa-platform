package com.arkaa.practitioner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.platform.persistence.ServiceMigrations;
import com.arkaa.practitioner.adapter.out.persistence.PractitionerStore;
import com.arkaa.practitioner.application.PractitionerRegistry;
import com.arkaa.practitioner.domain.PractitionerInput;
import com.arkaa.practitioner.domain.PractitionerInput.Engagement;
import com.arkaa.practitioner.domain.PractitionerInput.Type;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class PractitionerRegistryTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  @Test
  void register_doctorWithoutEmploymentLink_isPendingAndIdempotent() throws Exception {
    try (var connection = source().getConnection()) {
      connection.setAutoCommit(false);
      var client = JdbcClient.create(new SingleConnectionDataSource(connection, true));
      client.sql("set local role practitioner_fixture").update();
      bindTenant(client, TENANT);
      var registry = new PractitionerRegistry(new PractitionerStore(client));
      UUID request = UUID.randomUUID();
      var profile = registry.register(TENANT, ACTOR, request, fixture("PRC-001"));
      assertEquals("PENDING_CREDENTIALING", profile.status());
      assertEquals(0L, profile.version());
      assertEquals(profile, registry.register(TENANT, ACTOR, request, fixture("PRC-001")));
      assertThrows(
          IllegalStateException.class,
          () -> registry.register(TENANT, ACTOR, request, fixture("PRC-002")));
      bindTenant(client, OTHER_TENANT);
      assertFalse(registry.find(OTHER_TENANT, profile.id()).isPresent());
      connection.rollback();
    }
  }

  @Test
  void register_caseVariantRegistration_isRejectedWithinTheSameTenant() throws Exception {
    try (var connection = source().getConnection()) {
      connection.setAutoCommit(false);
      var client = JdbcClient.create(new SingleConnectionDataSource(connection, true));
      client.sql("set local role practitioner_fixture").update();
      bindTenant(client, TENANT);
      var registry = new PractitionerRegistry(new PractitionerStore(client));
      registry.register(TENANT, ACTOR, UUID.randomUUID(), fixture("PRC-001"));
      assertThrows(
          DuplicateKeyException.class,
          () -> registry.register(TENANT, ACTOR, UUID.randomUUID(), fixture("prc-001")));
      connection.rollback();
    }
  }

  private static PGSimpleDataSource source() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "practitioner_service");
    var admin = JdbcClient.create(source);
    admin
        .sql(
            """
            DO $$ BEGIN
              CREATE ROLE practitioner_fixture;
            EXCEPTION WHEN duplicate_object THEN NULL;
            END $$;
            """)
        .update();
    admin.sql("grant usage on schema practitioner_service to practitioner_fixture").update();
    admin
        .sql(
            "grant select, insert on practitioner_service.practitioner_master to practitioner_fixture")
        .update();
    return source;
  }

  private static void bindTenant(JdbcClient client, UUID tenant) {
    client
        .sql("select pg_catalog.set_config('app.tenant_id', ?, true)")
        .param(tenant.toString())
        .query(String.class)
        .single();
  }

  private static PractitionerInput fixture(String number) {
    return new PractitionerInput(
        Type.DOCTOR,
        "Example Practitioner",
        "+12025550123",
        Engagement.VISITING,
        "Example Council",
        number,
        LocalDate.of(2028, 4, 1));
  }
}
