package com.arkaa.auth.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.application.IdentityProviders.Provider;
import com.arkaa.auth.application.IdentitySettings;
import com.arkaa.auth.application.UserDirectory;
import com.arkaa.auth.domain.ClientSecret;
import com.arkaa.auth.domain.PasswordPolicy;
import com.arkaa.auth.domain.ProviderConfiguration;
import com.arkaa.auth.domain.SignInOptions;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class IdentityConfigurationStoreTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID ACTOR = UUID.randomUUID();
  private static JdbcTemplate admin;
  private static IdentityConfigurationStore store;
  private static EncryptedProviderSecrets secrets;

  @BeforeAll
  static void migrate() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "auth_service");
    admin = new JdbcTemplate(source);
    admin.execute("create role identity_runtime login password 'synthetic'");
    admin.execute("grant usage on schema auth_service to identity_runtime");
    admin.execute(
        "grant select, insert, update on auth_service.identity_setting,"
            + " auth_service.identity_provider to identity_runtime");
    admin.execute(
        "grant select, insert, update, delete on auth_service.identity_provider_secret"
            + " to identity_runtime");
    admin.execute("grant select, insert on auth_service.audit_log to identity_runtime");
    admin.execute("grant select, insert on auth_service.user_access to identity_runtime");

    var runtime = new PGSimpleDataSource();
    runtime.setURL(DATABASE.getJdbcUrl());
    runtime.setUser("identity_runtime");
    runtime.setPassword("synthetic");
    store = new IdentityConfigurationStore(runtime);
    secrets = new EncryptedProviderSecrets(runtime, new byte[32], "test-key-1");
  }

  @Test
  void settings_roundTripAndStayWithinTheirTenant() {
    var tenant = UUID.randomUUID();
    var other = UUID.randomUUID();
    assertEquals(Optional.empty(), store.find(tenant));
    assertEquals(SignInOptions.Settings.defaults(), store.read(tenant));

    var stricter =
        new IdentitySettings.Settings(
            new SignInOptions.Settings(true, true),
            new PasswordPolicy(14, true, true, true, true, 5, 90, 3),
            20);
    store.save(tenant, ACTOR, stricter);
    assertEquals(Optional.of(stricter), store.find(tenant));
    assertEquals(Optional.empty(), store.find(other));

    var relaxedTimeout =
        new IdentitySettings.Settings(stricter.signIn(), stricter.passwordPolicy(), 45);
    store.save(tenant, UUID.randomUUID(), relaxedTimeout);
    assertEquals(Optional.of(relaxedTimeout), store.find(tenant));
    assertEquals(
        1L,
        admin.queryForObject(
            "select version from auth_service.identity_setting where tenant_id = ?",
            Long.class,
            tenant));
  }

  @Test
  void settings_changeIsAuditedInTheSameTransactionWithBeforeAndAfter() {
    var tenant = UUID.randomUUID();
    var first =
        new IdentitySettings.Settings(
            new SignInOptions.Settings(true, true), PasswordPolicy.defaults(), 20);
    store.save(tenant, ACTOR, first);
    var second = new IdentitySettings.Settings(first.signIn(), first.passwordPolicy(), 15);
    store.save(tenant, ACTOR, second);

    var rows =
        admin.queryForList(
            "select created_by, entity_type, action, before_value::text as before,"
                + " after_value::text as after from auth_service.audit_log"
                + " where tenant_id = ? order by created_at, id",
            tenant);
    assertEquals(2, rows.size());
    assertEquals(ACTOR, rows.get(0).get("created_by"));
    assertEquals("IDENTITY_SETTING", rows.get(0).get("entity_type"));
    assertEquals("SETTINGS_UPDATED", rows.get(0).get("action"));
    assertTrue(rows.get(0).get("before").toString().contains("\"ssoEnabled\": false"));
    assertTrue(rows.get(0).get("after").toString().contains("\"ssoEnabled\": true"));
    assertTrue(rows.get(1).get("before").toString().contains("\"sessionIdleTimeoutMinutes\": 20"));
    assertTrue(rows.get(1).get("after").toString().contains("\"sessionIdleTimeoutMinutes\": 15"));
  }

  @Test
  void userAccountActions_areAuditedForTheTenantWithoutSecrets() {
    var tenant = UUID.randomUUID();
    var user = UUID.randomUUID();
    var request = UUID.randomUUID();
    store.record(
        tenant, ACTOR, user, UserDirectory.Action.UNLOCK, UserDirectory.Outcome.REQUESTED, null);
    store.record(
        tenant,
        ACTOR,
        user,
        UserDirectory.Action.PASSWORD_RESET,
        UserDirectory.Outcome.FAILED,
        null);
    store.record(
        tenant, ACTOR, user, UserDirectory.Action.CREATE, UserDirectory.Outcome.DONE, request);
    store.record(
        tenant, ACTOR, user, UserDirectory.Action.DISABLE, UserDirectory.Outcome.INCOMPLETE, null);

    var rows =
        admin.queryForList(
            "select entity_type, entity_id, created_by, action, after_value::text as after"
                + " from auth_service.audit_log where tenant_id = ? order by action",
            tenant);
    assertEquals(4, rows.size());
    assertEquals("CREATE", rows.get(0).get("action"));
    assertEquals("DISABLE_INCOMPLETE", rows.get(1).get("action"));
    assertEquals("{\"outcome\": \"INCOMPLETE\"}", rows.get(1).get("after"));
    rows.remove(1);
    assertEquals("PASSWORD_RESET_FAILED", rows.get(1).get("action"));
    assertEquals("UNLOCK", rows.get(2).get("action"));
    assertEquals(
        "{\"outcome\": \"DONE\", \"request\": \"" + request + "\"}", rows.get(0).get("after"));
    assertEquals("{\"outcome\": \"FAILED\"}", rows.get(1).get("after"));
    assertEquals("{\"outcome\": \"REQUESTED\"}", rows.get(2).get("after"));
    for (var row : rows) {
      assertEquals("USER_ACCOUNT", row.get("entity_type"));
      assertEquals(user, row.get("entity_id"));
      assertEquals(ACTOR, row.get("created_by"));
    }
    assertThrows(
        NullPointerException.class,
        () ->
            store.record(
                tenant,
                null,
                user,
                UserDirectory.Action.ENABLE,
                UserDirectory.Outcome.REQUESTED,
                null));
  }

  @Test
  void exportPages_recordOnlyUserIdsUnderTheExportIdForTheTenant() {
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var other = UUID.randomUUID();
    var exportId = UUID.randomUUID();
    var first = UUID.randomUUID();
    var second = UUID.randomUUID();

    store.record(tenant, facility, ACTOR, exportId, List.of(first, second));
    store.record(other, facility, ACTOR, UUID.randomUUID(), List.of(UUID.randomUUID()));

    var rows =
        admin.queryForList(
            "select export_id, facility_id, entity_type, created_by,"
                + " array_to_string(record_ids, ',') as ids"
                + " from auth_service.user_access where tenant_id = ?",
            tenant);
    assertEquals(1, rows.size());
    assertEquals(exportId, rows.get(0).get("export_id"));
    assertEquals(facility, rows.get(0).get("facility_id"));
    assertEquals("USER", rows.get(0).get("entity_type"));
    assertEquals(ACTOR, rows.get(0).get("created_by"));
    assertEquals(first + "," + second, rows.get(0).get("ids"));
    assertThrows(
        NullPointerException.class,
        () -> store.record(tenant, facility, null, exportId, List.of(first)));
    assertThrows(
        NullPointerException.class,
        () -> store.record(tenant, null, ACTOR, exportId, List.of(first)));
  }

  @Test
  void refusedExports_areAuditedWithTheExportIdAndFacilityOnly() {
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var exportId = UUID.randomUUID();
    var noFacility = UUID.randomUUID();

    store.refused(tenant, facility, ACTOR, exportId);
    store.refused(tenant, null, ACTOR, noFacility);
    store.refused(UUID.randomUUID(), facility, ACTOR, UUID.randomUUID());

    var rows =
        admin.queryForList(
            "select entity_type, entity_id, created_by, action, after_value::text as after"
                + " from auth_service.audit_log where tenant_id = ?",
            tenant);
    assertEquals(2, rows.size());
    var after = new HashMap<Object, Object>();
    rows.forEach(row -> after.put(row.get("entity_id"), row.get("after")));
    assertEquals("{\"outcome\": \"REFUSED\"}", after.get(noFacility));
    assertEquals(
        "{\"outcome\": \"REFUSED\", \"facility\": \"" + facility + "\"}", after.get(exportId));
    for (var row : rows) {
      assertEquals("USER_EXPORT", row.get("entity_type"));
      assertEquals("EXPORT_REFUSED", row.get("action"));
      assertEquals(ACTOR, row.get("created_by"));
    }
    assertThrows(NullPointerException.class, () -> store.refused(tenant, facility, null, exportId));
  }

  @Test
  void settings_auditIsImmutableAndRejectedChangesLeaveNoAudit() {
    var tenant = UUID.randomUUID();
    store.save(tenant, ACTOR, IdentitySettings.Settings.defaults());
    assertThrows(
        RuntimeException.class,
        () ->
            admin.update(
                "update auth_service.audit_log set action = 'X' where tenant_id = ?", tenant));
    assertThrows(
        RuntimeException.class,
        () -> admin.update("delete from auth_service.audit_log where tenant_id = ?", tenant));
    assertThrows(
        RuntimeException.class,
        () -> store.save(tenant, null, IdentitySettings.Settings.defaults()));
    assertEquals(
        1L,
        admin.queryForObject(
            "select count(*) from auth_service.audit_log where tenant_id = ?", Long.class, tenant));
  }

  @Test
  void providers_roundTripWithoutSecretsAndAreInvisibleToOtherTenants() {
    var tenant = UUID.randomUUID();
    var other = UUID.randomUUID();
    var created = new Provider(UUID.randomUUID(), configuration("Staff account"), false, false);
    store.save(tenant, ACTOR, "PROVIDER_CREATED", created);
    assertEquals(
        1,
        admin.queryForObject(
            "select count(*) from auth_service.audit_pending where tenant_id=? and entity_id=? and action='CREATE'",
            Integer.class,
            tenant,
            created.id()));

    var stored = store.find(tenant, created.id()).orElseThrow();
    assertEquals(created.configuration().displayName(), stored.configuration().displayName());
    assertEquals(List.of("example.org", "example.com"), stored.configuration().allowedDomains());
    assertFalse(stored.configuration().clientSecretSet());
    assertEquals(Optional.empty(), store.find(other, created.id()));
    assertEquals(List.of(), store.list(other));

    var enabled = new Provider(created.id(), created.configuration(), true, true);
    store.save(tenant, ACTOR, "PROVIDER_ENABLED", enabled);
    assertEquals(
        List.of(new SignInOptions.Provider("Staff account", true, true)), store.providers(tenant));

    var hijack = new Provider(created.id(), configuration("Hijack"), true, true);
    assertThrows(
        RuntimeException.class, () -> store.save(other, ACTOR, "PROVIDER_ENABLED", hijack));
    var unchanged = store.find(tenant, created.id()).orElseThrow();
    assertEquals("Staff account", unchanged.configuration().displayName());

    store.discard(other, ACTOR, created.id());
    assertTrue(store.find(tenant, created.id()).isPresent());

    store.discard(tenant, ACTOR, created.id());
    assertEquals(Optional.empty(), store.find(tenant, created.id()));
    assertEquals(List.of(), store.list(tenant));

    assertEquals(
        List.of("PROVIDER_CREATED", "PROVIDER_ENABLED", "PROVIDER_DELETED"),
        admin.queryForList(
            "select action from auth_service.audit_log where tenant_id = ?"
                + " and entity_id = ? order by created_at, id",
            String.class,
            tenant,
            created.id()));
    assertEquals(
        0L,
        admin.queryForObject(
            "select count(*) from auth_service.audit_log where tenant_id = ?", Long.class, other));
    var deleted =
        admin.queryForMap(
            "select before_value::text as before, after_value from auth_service.audit_log"
                + " where tenant_id = ? and action = 'PROVIDER_DELETED'",
            tenant);
    assertTrue(deleted.get("before").toString().contains("Staff account"));
    assertEquals(null, deleted.get("after_value"));
  }

  @Test
  void secrets_areStoredEncryptedBoundToTenantAndProviderAndRemovedOnDiscard() {
    var tenant = UUID.randomUUID();
    var provider = new Provider(UUID.randomUUID(), configuration("Federated staff"), false, false);
    store.save(tenant, ACTOR, "PROVIDER_CREATED", provider);
    var plain = "synthetic-client-secret-value";

    secrets.keep(tenant, ACTOR, provider.id(), ClientSecret.of(plain));
    assertTrue(store.find(tenant, provider.id()).orElseThrow().configuration().clientSecretSet());
    var stored =
        admin.queryForObject(
            "select secret_ciphertext from auth_service.identity_provider_secret"
                + " where tenant_id = ? and provider_id = ?",
            byte[].class,
            tenant,
            provider.id());
    assertFalse(new String(stored, StandardCharsets.UTF_8).contains(plain));
    assertEquals(plain, secrets.decrypt(tenant, provider.id(), stored));
    assertThrows(
        IllegalStateException.class,
        () -> secrets.decrypt(UUID.randomUUID(), provider.id(), stored));

    secrets.discard(tenant, provider.id());
    assertFalse(store.find(tenant, provider.id()).orElseThrow().configuration().clientSecretSet());
  }

  private static ProviderConfiguration configuration(String name) {
    return new ProviderConfiguration(
        name,
        ProviderConfiguration.Type.OIDC,
        "https://login.example.org/tenant",
        "arkaa-client",
        false,
        List.of("example.org", "example.com"),
        false,
        null);
  }
}
