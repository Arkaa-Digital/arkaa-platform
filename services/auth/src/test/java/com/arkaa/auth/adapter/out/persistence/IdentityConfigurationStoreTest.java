package com.arkaa.auth.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.application.IdentityProviders.Provider;
import com.arkaa.auth.application.IdentitySettings;
import com.arkaa.auth.domain.PasswordPolicy;
import com.arkaa.auth.domain.ProviderConfiguration;
import com.arkaa.auth.domain.SignInOptions;
import com.arkaa.platform.persistence.ServiceMigrations;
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
    admin.execute("grant select on auth_service.identity_provider_secret to identity_runtime");

    var runtime = new PGSimpleDataSource();
    runtime.setURL(DATABASE.getJdbcUrl());
    runtime.setUser("identity_runtime");
    runtime.setPassword("synthetic");
    store = new IdentityConfigurationStore(runtime);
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
  void providers_roundTripWithoutSecretsAndAreInvisibleToOtherTenants() {
    var tenant = UUID.randomUUID();
    var other = UUID.randomUUID();
    var created = new Provider(UUID.randomUUID(), configuration("Staff account"), false, false);
    store.save(tenant, ACTOR, created);

    var stored = store.find(tenant, created.id()).orElseThrow();
    assertEquals(created.configuration().displayName(), stored.configuration().displayName());
    assertEquals(List.of("example.org", "example.com"), stored.configuration().allowedDomains());
    assertFalse(stored.configuration().clientSecretSet());
    assertEquals(Optional.empty(), store.find(other, created.id()));
    assertEquals(List.of(), store.list(other));

    var enabled = new Provider(created.id(), created.configuration(), true, true);
    store.save(tenant, ACTOR, enabled);
    assertEquals(
        List.of(new SignInOptions.Provider("Staff account", true, true)), store.providers(tenant));

    var hijack = new Provider(created.id(), configuration("Hijack"), true, true);
    assertThrows(RuntimeException.class, () -> store.save(other, ACTOR, hijack));
    var unchanged = store.find(tenant, created.id()).orElseThrow();
    assertEquals("Staff account", unchanged.configuration().displayName());

    store.discard(other, ACTOR, created.id());
    assertTrue(store.find(tenant, created.id()).isPresent());

    store.discard(tenant, ACTOR, created.id());
    assertEquals(Optional.empty(), store.find(tenant, created.id()));
    assertEquals(List.of(), store.list(tenant));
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
