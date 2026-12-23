package com.arkaa.auth.application;

import com.arkaa.auth.domain.ClientSecret;
import com.arkaa.auth.domain.ProviderConfiguration;
import com.arkaa.auth.domain.SignInOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/** Single sign-on providers of one tenant; secrets go only to the vault, changes are audited. */
public final class IdentityProviders {
  private final Store store;
  private final SecretVault vault;
  private final Predicate<String> discovery;
  private final SignInSettings settings;
  private final Audit audit;

  public IdentityProviders(
      Store store,
      SecretVault vault,
      Predicate<String> discovery,
      SignInSettings settings,
      Audit audit) {
    this.store = Objects.requireNonNull(store);
    this.vault = Objects.requireNonNull(vault);
    this.discovery = Objects.requireNonNull(discovery);
    this.settings = Objects.requireNonNull(settings);
    this.audit = Objects.requireNonNull(audit);
  }

  public List<Provider> list(UUID tenant) {
    return store.list(Objects.requireNonNull(tenant));
  }

  public Provider create(
      UUID tenant, UUID actor, ProviderConfiguration configuration, ClientSecret secret) {
    requireActor(actor);
    Objects.requireNonNull(secret, "A client secret is required");
    var provider = new Provider(UUID.randomUUID(), withSecretSet(configuration), false, false);
    vault.keep(tenant, provider.id(), secret);
    store.save(tenant, provider);
    audit.record(tenant, actor, "PROVIDER_CREATED", null, provider);
    return provider;
  }

  public boolean test(UUID tenant, UUID actor, UUID id) {
    requireActor(actor);
    var before = existing(tenant, id);
    boolean working;
    try {
      working = discovery.test(before.configuration().issuer());
    } catch (RuntimeException unavailable) {
      working = false;
    }
    var after = new Provider(id, before.configuration(), before.enabled() && working, working);
    store.save(tenant, after);
    var action = working ? "PROVIDER_TESTED" : "PROVIDER_TEST_FAILED";
    audit.record(tenant, actor, action, before, after);
    return working;
  }

  public Provider enable(UUID tenant, UUID actor, UUID id) {
    requireActor(actor);
    var before = existing(tenant, id);
    if (!before.tested()) {
      throw new NotTested();
    }
    var after = new Provider(id, before.configuration(), true, true);
    store.save(tenant, after);
    audit.record(tenant, actor, "PROVIDER_ENABLED", before, after);
    return after;
  }

  public Provider disable(UUID tenant, UUID actor, UUID id) {
    requireActor(actor);
    var before = existing(tenant, id);
    var after = new Provider(id, before.configuration(), false, before.tested());
    requireSignInAfter(tenant, id, after);
    store.save(tenant, after);
    audit.record(tenant, actor, "PROVIDER_DISABLED", before, after);
    return after;
  }

  public void delete(UUID tenant, UUID actor, UUID id) {
    requireActor(actor);
    var before = existing(tenant, id);
    requireSignInAfter(tenant, id, null);
    store.discard(tenant, id);
    vault.discard(tenant, id);
    audit.record(tenant, actor, "PROVIDER_DELETED", before, null);
  }

  private void requireSignInAfter(UUID tenant, UUID id, Provider replacement) {
    var remaining = new ArrayList<SignInOptions.Provider>();
    for (var provider : store.list(tenant)) {
      var kept = provider.id().equals(id) ? replacement : provider;
      if (kept != null) {
        remaining.add(kept.signInOption());
      }
    }
    SignInOptions.validate(settings.read(tenant), remaining);
  }

  private Provider existing(UUID tenant, UUID id) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(id);
    return store.find(tenant, id).orElseThrow(NotFound::new);
  }

  private static void requireActor(UUID actor) {
    Objects.requireNonNull(actor, "An audit actor is required");
  }

  private static ProviderConfiguration withSecretSet(ProviderConfiguration value) {
    return new ProviderConfiguration(
        value.displayName(),
        value.type(),
        value.issuer(),
        value.clientId(),
        true,
        value.allowedDomains(),
        value.autoCreateUsers(),
        value.defaultRole());
  }

  /** A stored provider; it carries no secret, so it can be returned, logged and audited. */
  public record Provider(
      UUID id, ProviderConfiguration configuration, boolean enabled, boolean tested) {
    public Provider {
      Objects.requireNonNull(id);
      Objects.requireNonNull(configuration);
      if (enabled && !tested) {
        throw new NotTested();
      }
    }

    SignInOptions.Provider signInOption() {
      return new SignInOptions.Provider(configuration.displayName(), enabled, tested);
    }
  }

  /** Tenant-scoped storage; implementations must never return another tenant's rows. */
  public interface Store {
    List<Provider> list(UUID tenant);

    Optional<Provider> find(UUID tenant, UUID id);

    void save(UUID tenant, Provider provider);

    void discard(UUID tenant, UUID id);
  }

  /** Encrypted secret storage; it has no read operation for the API. */
  public interface SecretVault {
    void keep(UUID tenant, UUID provider, ClientSecret secret);

    void discard(UUID tenant, UUID provider);
  }

  @FunctionalInterface
  public interface SignInSettings {
    SignInOptions.Settings read(UUID tenant);
  }

  @FunctionalInterface
  public interface Audit {
    void record(UUID tenant, UUID actor, String action, Provider before, Provider after);
  }

  public static final class NotFound extends RuntimeException {
    public NotFound() {
      super("The identity provider was not found");
    }
  }

  public static final class NotTested extends IllegalStateException {
    public NotTested() {
      super("Test this provider successfully before enabling it");
    }
  }
}
