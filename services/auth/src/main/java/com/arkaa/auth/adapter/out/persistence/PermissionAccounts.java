package com.arkaa.auth.adapter.out.persistence;

import com.arkaa.auth.application.EffectivePermissions.Account;
import com.arkaa.auth.application.EffectivePermissions.AccountLookup;
import com.arkaa.auth.application.EffectivePermissions.Grant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class PermissionAccounts implements AccountLookup {
  private static final int MAX_PERMISSIONS = 10_000;
  private static final String ACCESS =
      """
      SELECT DISTINCT permission.code
      FROM auth_service.user_master AS staff
      JOIN auth_service.user_role_map AS assignment
        ON assignment.tenant_id = staff.tenant_id AND assignment.user_id = staff.id
      JOIN auth_service.role_master AS role
        ON role.tenant_id = assignment.tenant_id AND role.id = assignment.role_id
      JOIN auth_service.role_permission_map AS grant_map
        ON grant_map.tenant_id = role.tenant_id AND grant_map.role_id = role.id
      JOIN auth_service.permission_master AS permission
        ON permission.tenant_id = grant_map.tenant_id AND permission.id = grant_map.permission_id
      WHERE staff.tenant_id = ? AND staff.identity_subject = ? AND assignment.facility_id = ?
        AND staff.enabled AND assignment.active AND role.active
        AND staff.deleted_at IS NULL AND assignment.deleted_at IS NULL
        AND role.deleted_at IS NULL AND grant_map.deleted_at IS NULL AND permission.deleted_at IS NULL
      LIMIT ?
      """;

  private final JdbcTemplate jdbc;
  private final TransactionTemplate read;

  public PermissionAccounts(DataSource source) {
    jdbc = new JdbcTemplate(source);
    read = new TransactionTemplate(new JdbcTransactionManager(source));
    read.setReadOnly(true);
  }

  @Override
  public Optional<Account> find(UUID tenant, UUID facility, UUID user) {
    return Objects.requireNonNull(
        read.execute(status -> {
          jdbc.queryForObject(
              "SELECT pg_catalog.set_config('app.tenant_id', ?, true)",
              String.class,
              tenant.toString());
          var codes =
              jdbc.queryForList(ACCESS, String.class, tenant, user, facility, MAX_PERMISSIONS + 1);
          if (codes.isEmpty() || codes.size() > MAX_PERMISSIONS) {
            return Optional.empty();
          }
          return Optional.of(
              new Account(true, List.of(new Grant(facility, true, Set.copyOf(codes)))));
        }));
  }
}
