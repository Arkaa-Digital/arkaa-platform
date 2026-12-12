package com.arkaa.auth.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.arkaa.platform.persistence.ServiceMigrations;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class FacilityRoleGrantsTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void returnsOnlyActiveGrantsForTheSignedTenantFacilityAndSubject() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "auth_service");

    var admin = new JdbcTemplate(source);
    admin.execute("create role auth_runtime login password 'synthetic'");
    admin.execute("grant usage on schema auth_service to auth_runtime");
    admin.execute("grant select on all tables in schema auth_service to auth_runtime");

    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var subject = UUID.randomUUID();
    var staff = UUID.randomUUID();
    insertUser(admin, tenant, subject, staff);
    var otherStaff = UUID.randomUUID();
    var otherSubject = UUID.randomUUID();
    insertUser(admin, tenant, otherSubject, otherStaff);

    var secondFacility = UUID.randomUUID();
    grant(admin, tenant, facility, staff, facility, "BILLING_MANAGER", true, true);
    grant(admin, tenant, secondFacility, staff, null, "CASHIER", true, true);
    grant(admin, tenant, facility, staff, facility, "REVOKED", true, false);
    grant(admin, tenant, facility, staff, facility, "DISABLED", false, true);
    grant(admin, tenant, facility, staff, secondFacility, "WRONG_FACILITY", true, true);
    grant(admin, tenant, facility, otherStaff, null, "AUDITOR", true, true);

    var otherTenant = UUID.randomUUID();
    var staffInOtherTenant = UUID.randomUUID();
    insertUser(admin, otherTenant, subject, staffInOtherTenant);
    grant(admin, otherTenant, facility, staffInOtherTenant, null, "REVIEWER", true, true);

    var runtime = new PGSimpleDataSource();
    runtime.setURL(DATABASE.getJdbcUrl());
    runtime.setUser("auth_runtime");
    runtime.setPassword("synthetic");
    var accounts = new PermissionAccounts(runtime);

    assertEquals(List.of("BILLING_MANAGER"), accounts.activeRoles(tenant, facility, subject));
    assertEquals(List.of("CASHIER"), accounts.activeRoles(tenant, secondFacility, subject));
    assertEquals(List.of("AUDITOR"), accounts.activeRoles(tenant, facility, otherSubject));
    assertEquals(List.of("REVIEWER"), accounts.activeRoles(otherTenant, facility, subject));
    assertEquals(List.of(), accounts.activeRoles(tenant, UUID.randomUUID(), subject));

    admin.update("update auth_service.user_master set enabled = false where id = ?", staff);
    assertEquals(List.of(), accounts.activeRoles(tenant, facility, subject));
  }

  private static void insertUser(JdbcTemplate jdbc, UUID tenant, UUID subject, UUID staff) {
    jdbc.update(
        """
        insert into auth_service.user_master (id, tenant_id, identity_subject, enabled, created_by, updated_by)
        values (?, ?, ?, true, ?, ?)
        """,
        staff,
        tenant,
        subject,
        staff,
        staff);
  }

  private static void grant(
      JdbcTemplate jdbc,
      UUID tenant,
      UUID facility,
      UUID staff,
      UUID roleFacility,
      String code,
      boolean roleActive,
      boolean assignmentActive) {
    var role = UUID.randomUUID();
    jdbc.update(
        """
        insert into auth_service.role_master (id, tenant_id, facility_id, code, active, created_by, updated_by)
        values (?, ?, ?, ?, ?, ?, ?)
        """,
        role,
        tenant,
        roleFacility,
        code,
        roleActive,
        staff,
        staff);
    jdbc.update(
        """
        insert into auth_service.user_role_map
          (id, tenant_id, facility_id, user_id, role_id, active, created_by, updated_by)
        values (?, ?, ?, ?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        tenant,
        facility,
        staff,
        role,
        assignmentActive,
        staff,
        staff);
  }
}
