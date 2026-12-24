package com.arkaa.auth.adapter.out.persistence;

import com.arkaa.auth.application.EffectivePermissions.Account;
import com.arkaa.auth.application.EffectivePermissions.AccountLookup;
import com.arkaa.auth.application.EffectivePermissions.Grant;
import com.arkaa.auth.application.FacilityAssignments;
import com.arkaa.auth.application.FacilityLabels;
import com.arkaa.auth.application.FacilityRoleGrants;
import com.arkaa.kernel.domain.UuidV7;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class PermissionAccounts
    implements AccountLookup, FacilityAssignments, FacilityLabels, FacilityRoleGrants {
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
  private final UuidV7 ids = new UuidV7();
  private final TransactionTemplate read;
  private final TransactionTemplate write;

  public PermissionAccounts(DataSource source) {
    jdbc = new JdbcTemplate(source);
    var transactions = new JdbcTransactionManager(source);
    write = new TransactionTemplate(transactions);
    read = new TransactionTemplate(transactions);
    read.setReadOnly(true);
  }

  @Override
  public Optional<Account> find(UUID tenant, UUID facility, UUID user) {
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          var codes =
              jdbc.queryForList(ACCESS, String.class, tenant, user, facility, MAX_PERMISSIONS + 1);
          if (codes.isEmpty() || codes.size() > MAX_PERMISSIONS) {
            return Optional.empty();
          }
          return Optional.of(
              new Account(true, List.of(new Grant(facility, true, Set.copyOf(codes)))));
        }));
  }

  @Override
  public Map<UUID, Label> labels(UUID tenant, Collection<UUID> facilities) {
    if (facilities.isEmpty()) {
      return Map.of();
    }
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          var result = new HashMap<UUID, Label>();
          jdbc.query(
              """
              SELECT id, name, active FROM auth_service.facility_label
              WHERE tenant_id = ? AND id = ANY (?) AND deleted_at IS NULL
              """,
              row -> {
                result.put(
                    row.getObject(1, UUID.class), new Label(row.getString(2), row.getBoolean(3)));
              },
              tenant,
              facilities.toArray(UUID[]::new));
          return Map.copyOf(result);
        }));
  }

  @Override
  public List<UUID> assigned(UUID tenant, UUID subject) {
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          return jdbc.query(
              """
              SELECT DISTINCT a.facility_id FROM auth_service.user_master u
              JOIN auth_service.user_role_map a ON a.tenant_id = u.tenant_id AND a.user_id = u.id
              JOIN auth_service.role_master r ON r.tenant_id = a.tenant_id AND r.id = a.role_id
              WHERE u.tenant_id = ? AND u.identity_subject = ?
                AND u.enabled AND a.active AND r.active
                AND u.deleted_at IS NULL AND a.deleted_at IS NULL AND r.deleted_at IS NULL
              ORDER BY a.facility_id
              """,
              (row, index) -> row.getObject(1, UUID.class),
              tenant,
              subject);
        }));
  }

  @Override
  public List<String> activeRoles(UUID tenant, UUID facility, UUID subject) {
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          var roles =
              jdbc.queryForList(
                  """
                  SELECT DISTINCT role.code
                  FROM auth_service.user_master AS staff
                  JOIN auth_service.user_role_map AS assignment
                    ON assignment.tenant_id = staff.tenant_id AND assignment.user_id = staff.id
                  JOIN auth_service.role_master AS role
                    ON role.tenant_id = assignment.tenant_id AND role.id = assignment.role_id
                  WHERE staff.tenant_id = ? AND staff.identity_subject = ? AND assignment.facility_id = ?
                    AND (role.facility_id IS NULL OR role.facility_id = assignment.facility_id)
                    AND staff.enabled AND assignment.active AND role.active
                    AND staff.deleted_at IS NULL AND assignment.deleted_at IS NULL
                    AND role.deleted_at IS NULL
                  ORDER BY role.code LIMIT ?
                  """,
                  String.class,
                  tenant,
                  subject,
                  facility,
                  MAX_PERMISSIONS + 1);
          return roles.size() > MAX_PERMISSIONS ? List.of() : roles;
        }));
  }

  public List<UUID> activeSubjects(UUID tenant, UUID after, int limit) {
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          return jdbc.query(
              """
              SELECT identity_subject FROM auth_service.user_master
              WHERE tenant_id = ? AND enabled AND deleted_at IS NULL AND identity_subject > ?
              ORDER BY identity_subject LIMIT ?
              """,
              (row, index) -> row.getObject(1, UUID.class),
              tenant,
              after,
              limit);
        }));
  }

  public void disable(UUID tenant, UUID subject, UUID actor) {
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      jdbc.update(
          """
          UPDATE auth_service.user_master SET enabled = false, updated_by = ?
          WHERE tenant_id = ? AND identity_subject = ? AND enabled AND deleted_at IS NULL
          """,
          actor,
          tenant,
          subject);
    });
  }

  public void registerPermissions(UUID tenant, UUID actor, Set<String> codes) {
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      for (var code : codes) {
        jdbc.update(
            """
            INSERT INTO auth_service.permission_master (id, tenant_id, code, created_by, updated_by)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id, code) DO NOTHING
            """,
            ids.generate(),
            tenant,
            code,
            actor,
            actor);
      }
    });
  }

  private void tenantScope(UUID tenant) {
    jdbc.queryForObject(
        "SELECT pg_catalog.set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
  }
}
