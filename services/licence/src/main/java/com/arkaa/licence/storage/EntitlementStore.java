package com.arkaa.licence.storage;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.licence.domain.LicencePolicy;
import com.arkaa.licence.domain.LicencePolicy.Access;
import com.arkaa.licence.domain.LicencePolicy.State;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

public final class EntitlementStore {
  private static final Entitlement DENIED = new Entitlement(Access.DENIED, Map.of());

  private final JdbcTemplate jdbc;
  private final TransactionTemplate read;
  private final TransactionTemplate write;
  private final UuidV7 ids = new UuidV7();
  private final Duration suspensionWindow;

  public EntitlementStore(DataSource source, Duration suspensionWindow) {
    this.suspensionWindow = Objects.requireNonNull(suspensionWindow);
    if (suspensionWindow.isNegative()) {
      throw new IllegalArgumentException("Suspension window must not be negative");
    }
    jdbc = new JdbcTemplate(source);
    var transactions = new JdbcTransactionManager(source);
    write = new TransactionTemplate(transactions);
    read = new TransactionTemplate(transactions);
    read.setReadOnly(true);
  }

  public Entitlement resolve(UUID tenant, String module, Instant now) {
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          var rows =
              jdbc.query(
                  """
                  SELECT module.id, licence.state, licence.suspended_at
                  FROM licence_service.tenant_licence AS licence
                  JOIN licence_service.module_master AS module ON module.id = licence.module_id
                  WHERE licence.tenant_id = ? AND module.module_code = ?
                    AND licence.deleted_at IS NULL AND module.deleted_at IS NULL
                  LIMIT 1
                  """,
                  (row, index) -> {
                    var suspended = row.getObject("suspended_at", OffsetDateTime.class);
                    return new Licence(
                        row.getObject("id", UUID.class),
                        State.valueOf(row.getString("state")),
                        suspended == null ? null : suspended.toInstant());
                  },
                  tenant,
                  module);
          if (rows.isEmpty()) {
            return DENIED;
          }
          var licence = rows.getFirst();
          var access =
              LicencePolicy.access(licence.state(), licence.suspended(), now, suspensionWindow);
          if (access == Access.DENIED) {
            return DENIED;
          }
          var flags = new HashMap<String, Boolean>();
          jdbc.query(
              """
              SELECT flag_code, is_enabled FROM licence_service.feature_flag
              WHERE tenant_id = ? AND module_id = ? AND deleted_at IS NULL
              ORDER BY flag_code LIMIT 1001
              """,
              row -> {
                flags.put(row.getString("flag_code"), row.getBoolean("is_enabled"));
              },
              tenant,
              licence.module());
          if (flags.size() > 1000) {
            throw new IllegalStateException("Module flag limit exceeded");
          }
          return new Entitlement(access, flags);
        }));
  }

  /** Entry point for trusted operator changes. It is deliberately separate from the read API. */
  public boolean change(
      UUID tenant, UUID actor, String module, State state, long expectedVersion, Instant now) {
    return Boolean.TRUE.equals(
        write.execute(status -> {
          tenantScope(tenant);
          jdbc.queryForObject(
              "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))::text",
              String.class,
              "licence:" + tenant);
          var dependencies = new HashMap<String, Set<String>>();
          var states = new HashMap<String, State>();
          var modules = new HashMap<String, UUID>();
          jdbc.query(
              """
              SELECT module.id, module.module_code, module.required_module_codes, licence.state
              FROM licence_service.module_master AS module
              LEFT JOIN licence_service.tenant_licence AS licence
                ON licence.tenant_id = ? AND licence.module_id = module.id AND licence.deleted_at IS NULL
              WHERE module.deleted_at IS NULL ORDER BY module.module_code LIMIT 1001
              """,
              row -> {
                var code = row.getString("module_code");
                var required = row.getArray("required_module_codes");
                try {
                  dependencies.put(code, Set.of((String[]) required.getArray()));
                } finally {
                  required.free();
                }
                modules.put(code, row.getObject("id", UUID.class));
                if (row.getString("state") != null) {
                  states.put(code, State.valueOf(row.getString("state")));
                }
              },
              tenant);
          if (modules.size() > 1000 || !modules.containsKey(module)) {
            throw new IllegalArgumentException("Unknown module or catalogue limit exceeded");
          }
          states.put(module, state);
          LicencePolicy.validateDependencies(states, dependencies);
          var suspended =
              state == State.SUSPENDED ? OffsetDateTime.ofInstant(now, ZoneOffset.UTC) : null;
          if (expectedVersion == -1) {
            return jdbc.update(
                    """
                    INSERT INTO licence_service.tenant_licence
                      (id, tenant_id, module_id, state, suspended_at, created_by, updated_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (tenant_id, module_id) WHERE deleted_at IS NULL DO NOTHING
                    """,
                    ids.generate(),
                    tenant,
                    modules.get(module),
                    state.name(),
                    suspended,
                    actor,
                    actor)
                == 1;
          }
          return jdbc.update(
                  """
                  UPDATE licence_service.tenant_licence
                  SET state = ?, suspended_at = CASE WHEN state = 'SUSPENDED' AND ? = 'SUSPENDED'
                      THEN suspended_at ELSE ? END, updated_by = ?
                  WHERE tenant_id = ? AND module_id = ? AND version = ? AND deleted_at IS NULL
                  """,
                  state.name(),
                  state.name(),
                  suspended,
                  actor,
                  tenant,
                  modules.get(module),
                  expectedVersion)
              == 1;
        }));
  }

  private void tenantScope(UUID tenant) {
    jdbc.queryForObject(
        "SELECT pg_catalog.set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
  }

  public record Entitlement(Access access, Map<String, Boolean> flags) {
    public Entitlement {
      flags = Map.copyOf(flags);
    }
  }

  private record Licence(UUID module, State state, Instant suspended) {}
}
