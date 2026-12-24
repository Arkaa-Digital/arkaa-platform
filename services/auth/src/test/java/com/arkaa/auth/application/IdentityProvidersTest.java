package com.arkaa.auth.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.application.IdentityProviders.Provider;
import com.arkaa.auth.domain.ClientSecret;
import com.arkaa.auth.domain.ProviderConfiguration;
import com.arkaa.auth.domain.ProviderConfiguration.Type;
import com.arkaa.auth.domain.SignInOptions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentityProvidersTest {
  private static final String SECRET = "s3cr3t-value-never-shown";
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  private final Map<String, Provider> rows = new HashMap<>();
  private final Map<String, String> vault = new HashMap<>();
  private final List<String> audit = new ArrayList<>();
  private SignInOptions.Settings signIn = SignInOptions.Settings.defaults();
  private boolean discoveryWorks = true;
  private boolean vaultFails;
  private boolean storeFails;

  private final IdentityProviders providers =
      new IdentityProviders(
          new MemoryStore(),
          new IdentityProviders.SecretVault() {
            @Override
            public void keep(UUID tenant, UUID actor, UUID provider, ClientSecret secret) {
              if (vaultFails) {
                throw new IllegalStateException("vault unavailable");
              }
              vault.put(tenant + "/" + provider, secret.reveal());
            }

            @Override
            public void discard(UUID tenant, UUID provider) {
              vault.remove(tenant + "/" + provider);
            }
          },
          issuer -> discoveryWorks,
          tenant -> signIn);

  @Test
  void create_storesTheSecretOnlyInTheVaultAndStartsDisabledAndUntested() {
    var created = providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET));

    assertTrue(created.configuration().clientSecretSet());
    assertFalse(created.enabled());
    assertFalse(created.tested());
    assertEquals(SECRET, vault.get(TENANT + "/" + created.id()));
    assertFalse(created.toString().contains(SECRET));
    assertEquals(1, audit.size());
    assertTrue(audit.getFirst().startsWith("PROVIDER_CREATED|" + TENANT + "|" + ACTOR));
    assertTrue(audit.stream().noneMatch(line -> line.contains(SECRET)));
  }

  @Test
  void create_removesTheProviderAgainWhenTheSecretCannotBeKept() {
    vaultFails = true;

    assertThrows(
        IllegalStateException.class,
        () -> providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET)));
    assertTrue(rows.isEmpty());
    assertEquals(2, audit.size());
    assertTrue(audit.get(1).startsWith("PROVIDER_DELETED|" + TENANT + "|" + ACTOR));
  }

  @Test
  void create_keepsNoSecretWhenTheProviderCannotBeStored() {
    storeFails = true;

    assertThrows(
        IllegalStateException.class,
        () -> providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET)));
    assertTrue(rows.isEmpty());
    assertTrue(vault.isEmpty());
  }

  @Test
  void create_isRefusedBeforeAnythingIsStoredWhenSecretStorageIsNotReady() {
    var unready =
        new IdentityProviders(
            new MemoryStore(),
            new IdentityProviders.SecretVault() {
              @Override
              public void keep(UUID tenant, UUID actor, UUID provider, ClientSecret secret) {
                vault.put(tenant + "/" + provider, secret.reveal());
              }

              @Override
              public void discard(UUID tenant, UUID provider) {}

              @Override
              public boolean ready() {
                return false;
              }
            },
            issuer -> true,
            tenant -> signIn);

    assertThrows(
        IdentityProviders.SecretsUnavailable.class,
        () -> unready.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET)));
    assertTrue(rows.isEmpty());
    assertTrue(vault.isEmpty());
    assertTrue(audit.isEmpty());
  }

  @Test
  void update_keepsTheTestResultForCosmeticChangesAndClearsItForCredentials() {
    var created = providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET));
    providers.test(TENANT, ACTOR, created.id());
    providers.enable(TENANT, ACTOR, created.id());

    var cosmetic = config("Staff sign-in", "arkaa-client");
    var renamed = providers.update(TENANT, ACTOR, created.id(), cosmetic, null);
    assertTrue(renamed.enabled());
    assertTrue(renamed.tested());
    assertTrue(renamed.configuration().clientSecretSet());

    var otherClient = config("Staff sign-in", "other-client");
    var moved = providers.update(TENANT, ACTOR, created.id(), otherClient, null);
    assertFalse(moved.enabled());
    assertFalse(moved.tested());

    var rotated = ClientSecret.of("n3w");
    providers.update(TENANT, ACTOR, created.id(), otherClient, rotated);
    assertEquals("n3w", vault.get(TENANT + "/" + created.id()));
    assertTrue(audit.getLast().startsWith("PROVIDER_UPDATED|"));
    assertTrue(audit.stream().noneMatch(line -> line.contains(SECRET) || line.contains("n3w")));
  }

  @Test
  void update_thatWouldRemoveTheOnlySignInIsRefusedAndAnotherTenantGetsNotFound() {
    var created = providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET));
    providers.test(TENANT, ACTOR, created.id());
    providers.enable(TENANT, ACTOR, created.id());
    signIn = new SignInOptions.Settings(true, false);
    int audited = audit.size();
    var otherClient = config("Staff account", "other-client");

    assertThrows(
        IllegalArgumentException.class,
        () -> providers.update(TENANT, ACTOR, created.id(), otherClient, null));
    assertThrows(
        IdentityProviders.NotFound.class,
        () -> providers.update(OTHER_TENANT, ACTOR, created.id(), config(), null));
    assertEquals(audited, audit.size());
    assertTrue(providers.list(TENANT).getFirst().enabled());
  }

  @Test
  void enable_isRefusedUntilATestSucceeds() {
    var created = providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET));
    assertThrows(
        IdentityProviders.NotTested.class, () -> providers.enable(TENANT, ACTOR, created.id()));

    discoveryWorks = false;
    assertFalse(providers.test(TENANT, ACTOR, created.id()));
    assertThrows(
        IdentityProviders.NotTested.class, () -> providers.enable(TENANT, ACTOR, created.id()));

    discoveryWorks = true;
    assertTrue(providers.test(TENANT, ACTOR, created.id()));
    assertTrue(providers.enable(TENANT, ACTOR, created.id()).enabled());
    assertTrue(audit.stream().noneMatch(line -> line.contains(SECRET)));
  }

  @Test
  void failedRetest_preservesTheEnabledProviderAndRecordsFailure() {
    var created = providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET));
    assertTrue(providers.test(TENANT, ACTOR, created.id()));
    providers.enable(TENANT, ACTOR, created.id());
    signIn = new SignInOptions.Settings(true, false);
    discoveryWorks = false;

    assertFalse(providers.test(TENANT, ACTOR, created.id()));

    var stored = providers.list(TENANT).getFirst();
    assertTrue(stored.enabled());
    assertFalse(stored.tested());
    assertEquals(
        List.of("Staff account"),
        SignInOptions.providerNames(signIn, List.of(stored.signInOption())));
    assertTrue(audit.getLast().startsWith("PROVIDER_TEST_FAILED|"));
  }

  @Test
  void anotherTenantCannotSeeOrChangeTheProvider() {
    var created = providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET));

    assertEquals(List.of(), providers.list(OTHER_TENANT));
    assertThrows(
        IdentityProviders.NotFound.class, () -> providers.test(OTHER_TENANT, ACTOR, created.id()));
    assertThrows(
        IdentityProviders.NotFound.class,
        () -> providers.delete(OTHER_TENANT, ACTOR, created.id()));
    assertEquals(1, providers.list(TENANT).size());
  }

  @Test
  void disablingOrDeletingTheLastWorkingProvider_isRefusedWhileLocalLoginIsOff() {
    var created = providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET));
    providers.test(TENANT, ACTOR, created.id());
    providers.enable(TENANT, ACTOR, created.id());
    signIn = new SignInOptions.Settings(true, false);

    assertThrows(
        IllegalArgumentException.class, () -> providers.disable(TENANT, ACTOR, created.id()));
    assertThrows(
        IllegalArgumentException.class, () -> providers.delete(TENANT, ACTOR, created.id()));
    assertTrue(providers.list(TENANT).getFirst().enabled());
  }

  @Test
  void delete_removesTheSecretAndAuditsTheChange() {
    var created = providers.create(TENANT, ACTOR, config(), ClientSecret.of(SECRET));

    providers.delete(TENANT, ACTOR, created.id());
    assertEquals(List.of(), providers.list(TENANT));
    assertFalse(vault.containsKey(TENANT + "/" + created.id()));
    assertTrue(audit.getLast().startsWith("PROVIDER_DELETED|"));
  }

  private static ProviderConfiguration config() {
    return config("Staff account", "arkaa-client");
  }

  private static ProviderConfiguration config(String name, String client) {
    return new ProviderConfiguration(
        name,
        Type.OIDC,
        "https://login.example.org/tenant",
        client,
        false,
        List.of("example.org"),
        false,
        null);
  }

  private final class MemoryStore implements IdentityProviders.Store {
    @Override
    public List<Provider> list(UUID tenant) {
      var found = new ArrayList<Provider>();
      for (var row : rows.entrySet()) {
        if (row.getKey().startsWith(tenant + "/")) {
          found.add(row.getValue());
        }
      }
      return List.copyOf(found);
    }

    @Override
    public Optional<Provider> find(UUID tenant, UUID id) {
      return Optional.ofNullable(rows.get(tenant + "/" + id));
    }

    @Override
    public void save(UUID tenant, UUID actor, String action, Provider provider) {
      if (storeFails) {
        throw new IllegalStateException("store unavailable");
      }
      var before = rows.put(tenant + "/" + provider.id(), provider);
      audit.add(action + "|" + tenant + "|" + actor + "|" + before + "|" + provider);
    }

    @Override
    public void discard(UUID tenant, UUID actor, UUID id) {
      var before = rows.remove(tenant + "/" + id);
      if (before != null) {
        audit.add("PROVIDER_DELETED|" + tenant + "|" + actor + "|" + before + "|null");
      }
    }
  }
}
