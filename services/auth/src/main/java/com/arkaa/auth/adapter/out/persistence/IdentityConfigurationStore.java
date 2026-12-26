package com.arkaa.auth.adapter.out.persistence;

import com.arkaa.auth.application.IdentityProviders;
import com.arkaa.auth.application.IdentityProviders.Provider;
import com.arkaa.auth.application.IdentitySettings;
import com.arkaa.auth.application.UserDirectory;
import com.arkaa.auth.domain.PasswordPolicy;
import com.arkaa.auth.domain.ProviderConfiguration;
import com.arkaa.auth.domain.SignInOptions;
import com.arkaa.kernel.domain.UuidV7;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tenant-scoped storage of sign-in settings and single sign-on providers. Every statement runs
 * after the tenant scope is set, so row-level security limits it to the caller's tenant; no query
 * reads the client secret table.
 */
public final class IdentityConfigurationStore
    implements IdentitySettings.Store,
        IdentityProviders.Store,
        IdentityProviders.SignInSettings,
        UserDirectory.Audit,
        UserDirectory.ExportRecord {
  private static final String PROVIDER_COLUMNS =
      """
      p.id, p.display_name, p.provider_type, p.issuer, p.client_id, p.allowed_domains,
      p.auto_create_users, p.default_role, p.enabled, p.tested,
      EXISTS (SELECT 1 FROM auth_service.identity_provider_secret s
              WHERE s.tenant_id = p.tenant_id AND s.provider_id = p.id) AS secret_set
      """;

  private final JdbcTemplate jdbc;
  private final UuidV7 ids = new UuidV7();
  private final TransactionTemplate read;
  private final TransactionTemplate write;

  public IdentityConfigurationStore(DataSource source) {
    jdbc = new JdbcTemplate(source);
    var transactions = new JdbcTransactionManager(source);
    write = new TransactionTemplate(transactions);
    read = new TransactionTemplate(transactions);
    read.setReadOnly(true);
  }

  @Override
  public Optional<IdentitySettings.Settings> find(UUID tenant) {
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          return jdbc
              .query(
                  """
                  SELECT sso_enabled, local_login_enabled, password_min_length,
                         password_require_uppercase, password_require_lowercase,
                         password_require_digit, password_require_special,
                         password_history_count, password_max_age_days,
                         password_lockout_threshold, session_idle_timeout_minutes
                  FROM auth_service.identity_setting
                  WHERE tenant_id = ? AND deleted_at IS NULL
                  """,
                  (row, index) -> settings(row),
                  tenant)
              .stream()
              .findFirst();
        }));
  }

  @Override
  public SignInOptions.Settings read(UUID tenant) {
    return find(tenant)
        .map(IdentitySettings.Settings::signIn)
        .orElseGet(SignInOptions.Settings::defaults);
  }

  @Override
  public List<SignInOptions.Provider> providers(UUID tenant) {
    return list(tenant).stream().map(IdentityConfigurationStore::signInOption).toList();
  }

  @Override
  public void save(UUID tenant, UUID actor, IdentitySettings.Settings settings) {
    Objects.requireNonNull(actor, "An audit actor is required");
    var policy = settings.passwordPolicy();
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      var before =
          jdbc
              .query(
                  """
                  SELECT sso_enabled, local_login_enabled, password_min_length,
                         password_require_uppercase, password_require_lowercase,
                         password_require_digit, password_require_special,
                         password_history_count, password_max_age_days,
                         password_lockout_threshold, session_idle_timeout_minutes
                  FROM auth_service.identity_setting
                  WHERE tenant_id = ? AND deleted_at IS NULL
                  FOR UPDATE
                  """,
                  (row, index) -> settings(row),
                  tenant)
              .stream()
              .findFirst()
              .orElseGet(IdentitySettings.Settings::defaults);
      jdbc.update(
          """
          INSERT INTO auth_service.identity_setting (
            id, tenant_id, created_by, updated_by, sso_enabled, local_login_enabled,
            password_min_length, password_require_uppercase, password_require_lowercase,
            password_require_digit, password_require_special, password_history_count,
            password_max_age_days, password_lockout_threshold, session_idle_timeout_minutes)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
          ON CONFLICT (tenant_id) DO UPDATE SET
            updated_by = EXCLUDED.updated_by,
            sso_enabled = EXCLUDED.sso_enabled,
            local_login_enabled = EXCLUDED.local_login_enabled,
            password_min_length = EXCLUDED.password_min_length,
            password_require_uppercase = EXCLUDED.password_require_uppercase,
            password_require_lowercase = EXCLUDED.password_require_lowercase,
            password_require_digit = EXCLUDED.password_require_digit,
            password_require_special = EXCLUDED.password_require_special,
            password_history_count = EXCLUDED.password_history_count,
            password_max_age_days = EXCLUDED.password_max_age_days,
            password_lockout_threshold = EXCLUDED.password_lockout_threshold,
            session_idle_timeout_minutes = EXCLUDED.session_idle_timeout_minutes
          """,
          ids.generate(),
          tenant,
          actor,
          actor,
          settings.signIn().ssoEnabled(),
          settings.signIn().localLoginEnabled(),
          policy.minLength(),
          policy.requireUppercase(),
          policy.requireLowercase(),
          policy.requireDigit(),
          policy.requireSpecial(),
          policy.historyCount(),
          policy.maxAgeDays(),
          policy.lockoutThreshold(),
          settings.sessionIdleTimeoutMinutes());
      jdbc.update(
          """
          INSERT INTO auth_service.audit_log (
            id, tenant_id, created_by, entity_type, entity_id, action, before_value, after_value)
          SELECT ?, ?, ?, 'IDENTITY_SETTING', id, 'SETTINGS_UPDATED', ?::jsonb, ?::jsonb
          FROM auth_service.identity_setting
          WHERE tenant_id = ?
          """,
          ids.generate(),
          tenant,
          actor,
          json(before),
          json(settings),
          tenant);
    });
  }

  /** Audit values of the settings: booleans and numbers only, so nothing needs escaping. */
  static String json(IdentitySettings.Settings settings) {
    var policy = settings.passwordPolicy();
    return """
    {"ssoEnabled":%s,"localLoginEnabled":%s,"passwordMinLength":%d,\
    "passwordRequireUppercase":%s,"passwordRequireLowercase":%s,\
    "passwordRequireDigit":%s,"passwordRequireSpecial":%s,"passwordHistoryCount":%d,\
    "passwordMaxAgeDays":%d,"passwordLockoutThreshold":%d,"sessionIdleTimeoutMinutes":%d}\
    """
        .formatted(
            settings.signIn().ssoEnabled(),
            settings.signIn().localLoginEnabled(),
            policy.minLength(),
            policy.requireUppercase(),
            policy.requireLowercase(),
            policy.requireDigit(),
            policy.requireSpecial(),
            policy.historyCount(),
            policy.maxAgeDays(),
            policy.lockoutThreshold(),
            settings.sessionIdleTimeoutMinutes());
  }

  @Override
  public List<Provider> list(UUID tenant) {
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          return jdbc.query(
              "SELECT "
                  + PROVIDER_COLUMNS
                  + " FROM auth_service.identity_provider p"
                  + " WHERE p.tenant_id = ? AND p.deleted_at IS NULL"
                  + " ORDER BY lower(p.display_name), p.id",
              (row, index) -> provider(row),
              tenant);
        }));
  }

  @Override
  public Optional<Provider> find(UUID tenant, UUID id) {
    return Objects.requireNonNull(
        read.execute(status -> {
          tenantScope(tenant);
          return jdbc
              .query(
                  "SELECT "
                      + PROVIDER_COLUMNS
                      + " FROM auth_service.identity_provider p"
                      + " WHERE p.tenant_id = ? AND p.id = ? AND p.deleted_at IS NULL",
                  (row, index) -> provider(row),
                  tenant,
                  id)
              .stream()
              .findFirst();
        }));
  }

  @Override
  public void save(UUID tenant, UUID actor, String action, Provider provider) {
    Objects.requireNonNull(actor, "An audit actor is required");
    Objects.requireNonNull(action, "An audit action is required");
    var configuration = provider.configuration();
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      var before = providerSnapshot(tenant, provider.id());
      jdbc.update(
          """
          INSERT INTO auth_service.identity_provider (
            id, tenant_id, created_by, updated_by, display_name, provider_type, issuer,
            client_id, allowed_domains, auto_create_users, default_role, enabled, tested)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?, string_to_array(?, ','), ?, ?, ?, ?)
          ON CONFLICT (id) DO UPDATE SET
            updated_by = EXCLUDED.updated_by,
            display_name = EXCLUDED.display_name,
            provider_type = EXCLUDED.provider_type,
            issuer = EXCLUDED.issuer,
            client_id = EXCLUDED.client_id,
            allowed_domains = EXCLUDED.allowed_domains,
            auto_create_users = EXCLUDED.auto_create_users,
            default_role = EXCLUDED.default_role,
            enabled = EXCLUDED.enabled,
            tested = EXCLUDED.tested
          WHERE auth_service.identity_provider.tenant_id = EXCLUDED.tenant_id
            AND auth_service.identity_provider.deleted_at IS NULL
          """,
          provider.id(),
          tenant,
          actor,
          actor,
          configuration.displayName(),
          configuration.type().name(),
          configuration.issuer(),
          configuration.clientId(),
          String.join(",", configuration.allowedDomains()),
          configuration.autoCreateUsers(),
          configuration.defaultRole(),
          provider.enabled(),
          provider.tested());
      var after = providerSnapshot(tenant, provider.id());
      if (after != null) {
        auditProvider(tenant, actor, provider.id(), action, before, after);
      }
    });
  }

  @Override
  public void discard(UUID tenant, UUID actor, UUID id) {
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      var before = providerSnapshot(tenant, id);
      var removed =
          jdbc.update(
              """
              UPDATE auth_service.identity_provider
              SET deleted_at = statement_timestamp(), deleted_by = ?, updated_by = ?, enabled = false
              WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL
              """,
              actor,
              actor,
              tenant,
              id);
      if (removed == 1) {
        auditProvider(tenant, actor, id, "PROVIDER_DELETED", before, null);
      }
    });
  }

  /** The provider row as audit JSON (it holds no secret), locked for the change; null if absent. */
  private String providerSnapshot(UUID tenant, UUID id) {
    return jdbc
        .query(
            """
            SELECT (to_jsonb(p) - ARRAY['tenant_id', 'facility_id', 'created_at', 'created_by',
                    'updated_at', 'updated_by', 'version', 'deleted_at', 'deleted_by'])::text
            FROM auth_service.identity_provider p
            WHERE p.tenant_id = ? AND p.id = ? AND p.deleted_at IS NULL
            FOR UPDATE
            """,
            (row, index) -> row.getString(1),
            tenant,
            id)
        .stream()
        .findFirst()
        .orElse(null);
  }

  /** Audits a user account action; the record names the action and outcome, never a secret. */
  @Override
  public void record(
      UUID tenant,
      UUID actor,
      UUID user,
      UserDirectory.Action action,
      UserDirectory.Outcome outcome,
      UUID request) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(actor, "An audit actor is required");
    Objects.requireNonNull(user);
    Objects.requireNonNull(action);
    Objects.requireNonNull(outcome);
    var after =
        request == null
            ? "{\"outcome\":\"" + outcome.name() + "\"}"
            : "{\"outcome\":\"" + outcome.name() + "\",\"request\":\"" + request + "\"}";
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      jdbc.update(
          """
          INSERT INTO auth_service.audit_log (
            id, tenant_id, created_by, entity_type, entity_id, action, after_value)
          VALUES (?, ?, ?, 'USER_ACCOUNT', ?, ?, ?::jsonb)
          """,
          ids.generate(),
          tenant,
          actor,
          user,
          switch (outcome) {
            case FAILED -> action.name() + "_FAILED";
            case INCOMPLETE -> action.name() + "_INCOMPLETE";
            default -> action.name();
          },
          after);
    });
  }

  /**
   * CORE-049: records the ids of the users one export page returned under the export id, with the
   * facility the export was checked for, in the caller's tenant only; no names, e-mail addresses or
   * other account data. A failure propagates, so the page is not served.
   */
  @Override
  public void record(UUID tenant, UUID facility, UUID actor, UUID exportId, List<UUID> users) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(facility, "The export facility is required");
    Objects.requireNonNull(actor, "An audit actor is required");
    Objects.requireNonNull(exportId);
    var returned = List.copyOf(users);
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      jdbc.update(
          """
          INSERT INTO auth_service.user_access (
            id, tenant_id, facility_id, export_id, entity_type, record_ids, created_by, updated_by)
          VALUES (?, ?, ?, ?, ?, CAST(? AS uuid[]), ?, ?)
          """,
          ids.generate(),
          tenant,
          facility,
          exportId,
          UserDirectory.EXPORT_ENTITY,
          "{" + String.join(",", returned.stream().map(UUID::toString).toList()) + "}",
          actor,
          actor);
    });
  }

  /**
   * CORE-049: audits a refused export id in the account audit of the caller's tenant: the export id
   * and the request facility only, no rows and no account data.
   */
  @Override
  public void refused(UUID tenant, UUID facility, UUID actor, UUID exportId) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(actor, "An audit actor is required");
    Objects.requireNonNull(exportId);
    var after =
        facility == null
            ? "{\"outcome\":\"REFUSED\"}"
            : "{\"outcome\":\"REFUSED\",\"facility\":\"" + facility + "\"}";
    write.executeWithoutResult(status -> {
      tenantScope(tenant);
      jdbc.update(
          """
          INSERT INTO auth_service.audit_log (
            id, tenant_id, created_by, entity_type, entity_id, action, after_value)
          VALUES (?, ?, ?, 'USER_EXPORT', ?, 'EXPORT_REFUSED', ?::jsonb)
          """,
          ids.generate(),
          tenant,
          actor,
          exportId,
          after);
    });
  }

  private void auditProvider(
      UUID tenant, UUID actor, UUID id, String action, String before, String after) {
    jdbc.update(
        """
        INSERT INTO auth_service.audit_log (
          id, tenant_id, created_by, entity_type, entity_id, action, before_value, after_value)
        VALUES (?, ?, ?, 'IDENTITY_PROVIDER', ?, ?, ?::jsonb, ?::jsonb)
        """,
        ids.generate(),
        tenant,
        actor,
        id,
        action,
        before,
        after);
  }

  private static SignInOptions.Provider signInOption(Provider provider) {
    return new SignInOptions.Provider(
        provider.configuration().displayName(), provider.enabled(), provider.tested());
  }

  private static IdentitySettings.Settings settings(ResultSet row) throws SQLException {
    return new IdentitySettings.Settings(
        new SignInOptions.Settings(
            row.getBoolean("sso_enabled"), row.getBoolean("local_login_enabled")),
        new PasswordPolicy(
            row.getInt("password_min_length"),
            row.getBoolean("password_require_uppercase"),
            row.getBoolean("password_require_lowercase"),
            row.getBoolean("password_require_digit"),
            row.getBoolean("password_require_special"),
            row.getInt("password_history_count"),
            row.getInt("password_max_age_days"),
            row.getInt("password_lockout_threshold")),
        row.getInt("session_idle_timeout_minutes"));
  }

  private static Provider provider(ResultSet row) throws SQLException {
    return new Provider(
        row.getObject("id", UUID.class),
        new ProviderConfiguration(
            row.getString("display_name"),
            ProviderConfiguration.Type.valueOf(row.getString("provider_type")),
            row.getString("issuer"),
            row.getString("client_id"),
            row.getBoolean("secret_set"),
            domains(row.getArray("allowed_domains")),
            row.getBoolean("auto_create_users"),
            row.getString("default_role")),
        row.getBoolean("enabled"),
        row.getBoolean("tested"));
  }

  private static List<String> domains(Array value) throws SQLException {
    if (value == null) {
      return List.of();
    }
    return Arrays.stream((Object[]) value.getArray()).map(String.class::cast).toList();
  }

  private void tenantScope(UUID tenant) {
    jdbc.queryForObject(
        "SELECT pg_catalog.set_config('app.tenant_id', ?, true)",
        String.class,
        Objects.requireNonNull(tenant).toString());
  }
}
