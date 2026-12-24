package com.arkaa.organisation.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class OrganisationTenantsTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID FIRST = UUID.fromString("10000000-0000-0000-0000-000000000001");
  private static final UUID SECOND = UUID.fromString("20000000-0000-0000-0000-000000000002");
  private static final UUID REMOVED = UUID.fromString("30000000-0000-0000-0000-000000000003");
  private static final UUID ACTOR = UUID.randomUUID();
  private static PGSimpleDataSource source;

  @BeforeAll
  static void migrate() {
    source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "organisation_service");
    var admin = new JdbcTemplate(source);
    admin.execute("create role org_runtime nologin");
    admin.execute("create role org_other nologin");
    for (var role : List.of("org_runtime", "org_other")) {
      admin.execute("grant usage on schema organisation_service to " + role);
      admin.execute("grant select on all tables in schema organisation_service to " + role);
    }
    admin.execute(
        "grant execute on function organisation_service.list_tenant_ids() to org_runtime");
    admin.execute("grant insert on organisation_service.event_backfill to org_runtime");
    for (var id : List.of(FIRST, SECOND, REMOVED)) {
      var removed = id.equals(REMOVED);
      admin.update(
          """
          insert into organisation_service.tenant_master
            (id, code, legal_name, display_name, slug, tenant_type, country_code, currency_code,
             default_timezone, plan_tier, deployment_profile, data_region, contract_start,
             primary_contact, status, created_by, updated_by, deleted_at, deleted_by)
          values (?, ?, 'Sample Legal', 'Sample', ?, 'CLINIC', 'IN', 'INR', 'Asia/Kolkata',
                  'STARTER', 'COMPACT', 'IN', current_date, '{}', 'ACTIVE', ?, ?,
                  case when ? then now() end, ?)
          """,
          id,
          id.toString().substring(0, 8),
          id.toString(),
          ACTOR,
          ACTOR,
          removed,
          removed ? ACTOR : null);
    }
  }

  @Test
  void listsTheIdsOfTenantsThatAreNotDeleted() throws Exception {
    try (var connection = source.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      jdbc.execute("set local role org_runtime");
      var tenants = new OrganisationTenants(jdbc).tenants();
      assertEquals(List.of(new TenantContext(FIRST), new TenantContext(SECOND)), tenants);
      connection.rollback();
    }
  }

  @Test
  void keepsTenantIsolationForTheApplicationRole() throws Exception {
    try (var connection = source.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      jdbc.execute("set local role org_runtime");
      jdbc.queryForObject("select set_config('app.tenant_listing', 'on', true)", String.class);
      assertEquals(
          0,
          jdbc.queryForObject(
              "select count(*) from organisation_service.tenant_master", Integer.class));
      new OrganisationTenants(jdbc).tenants();
      assertEquals(
          "on",
          jdbc.queryForObject("select current_setting('app.tenant_listing', true)", String.class));
      connection.rollback();
    }
  }

  @Test
  void claimsEachBackfillOncePerTenant() throws Exception {
    try (var connection = source.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      jdbc.execute("set local role org_runtime");
      var store = new OrganisationStore(jdbc);
      for (var tenant : List.of(FIRST, SECOND)) {
        jdbc.queryForObject(
            "select set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
        PersistenceContext.run(
            new TenantContext(tenant),
            OrganisationTenants.SYSTEM_ACTOR,
            () -> {
              assertTrue(store.claimBackfill("facility-labels-v1"));
              assertFalse(store.claimBackfill("facility-labels-v1"));
            });
      }
      connection.rollback();
    }
  }

  @Test
  void refusesRolesWithoutTheListingGrant() throws Exception {
    try (var connection = source.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      jdbc.execute("set local role org_other");
      assertThrows(DataAccessException.class, () -> new OrganisationTenants(jdbc).tenants());
      connection.rollback();
    }
  }

  @Test
  void recordsChangesUnderAFixedSystemActor() {
    assertEquals(OrganisationTenants.SYSTEM_ACTOR, new OrganisationTenants(null).systemActor());
    var name = "arkaa:organisation_service:system".getBytes(StandardCharsets.UTF_8);
    assertEquals(UUID.nameUUIDFromBytes(name), OrganisationTenants.SYSTEM_ACTOR);
  }
}
