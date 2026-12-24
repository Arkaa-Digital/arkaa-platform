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

/**
 * Single sign-on providers of one tenant; secrets go only to the vault, and every change is audited
 * in the same transaction as the change (see {@link Store#save}).
 */
public final class IdentityProviders {
  private final Store store;
  private final SecretVault vault;
  private final Predicate<String> discovery;
  private final SignInSettings settings;

  public IdentityProviders(
      Store store, SecretVault vault, Predicate<String> discovery, SignInSettings settings) {
    this.store = Objects.requireNonNull(store);
    this.vault = Objects.requireNonNull(vault);
    this.discovery = Objects.requireNonNull(discovery);
    this.settings = Objects.requireNonNull(settings);
  }

  public List<Provider> list(UUID tenant) {
    return store.list(Objects.requireNonNull(tenant));
  }

  public Provider create(
      UUID tenant, UUID actor, ProviderConfiguration configuration, ClientSecret secret) {
    requireActor(actor);
    Objects.requireNonNull(secret, "A client secret is required");
    if (!vault.ready()) {
      throw new SecretsUnavailable();
    }
    var provider = new Provider(UUID.randomUUID(), withSecretSet(configuration), false, false);
    store.save(tenant, actor, "PROVIDER_CREATED", provider);
    try {
      vault.keep(tenant, actor, provider.id(), secret);
    } catch (RuntimeException failed) {
      // A provider is never left without its secret: the stored row is removed again (audited).
      store.discard(tenant, actor, provider.id());
      throw failed;
    }
    return provider;
  }

  /**
   * Updates a provider. A changed type, issuer, client or secret clears its test result and
   * disables it until it is tested again; that is refused while it is the only way to sign in.
   */
  public Provider update(
      UUID tenant, UUID actor, UUID id, ProviderConfiguration configuration, ClientSecret secret) {
    requireActor(actor);
    Objects.requireNonNull(configuration);
    var before = existing(tenant, id);
    if (secret != null && !vault.ready()) {
      throw new SecretsUnavailable();
    }
    var old = before.configuration();
    boolean credentialsChanged =
        secret != null
            || old.type() != configuration.type()
            || !old.issuer().equals(configuration.issuer())
            || !old.clientId().equals(configuration.clientId());
    var kept =
        old.clientSecretSet() || secret != null ? withSecretSet(configuration) : configuration;
    boolean tested = before.tested() && !credentialsChanged;
    var after = new Provider(id, kept, before.enabled() && tested, tested);
    requireSignInAfter(tenant, id, after);
    store.save(tenant, actor, "PROVIDER_UPDATED", after);
    if (secret != null) {
      vault.keep(tenant, actor, id, secret);
    }
    return after;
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
    var after = new Provider(id, before.configuration(), before.enabled(), working);
    store.save(tenant, actor, working ? "PROVIDER_TESTED" : "PROVIDER_TEST_FAILED", after);
    return working;
  }

  public Provider enable(UUID tenant, UUID actor, UUID id) {
    requireActor(actor);
    var before = existing(tenant, id);
    if (!before.tested()) {
      throw new NotTested();
    }
    var after = new Provider(id, before.configuration(), true, true);
    store.save(tenant, actor, "PROVIDER_ENABLED", after);
    return after;
  }

  public Provider disable(UUID tenant, UUID actor, UUID id) {
    requireActor(actor);
    var before = existing(tenant, id);
    var after = new Provider(id, before.configuration(), false, before.tested());
    requireSignInAfter(tenant, id, after);
    store.save(tenant, actor, "PROVIDER_DISABLED", after);
    return after;
  }

  public void delete(UUID tenant, UUID actor, UUID id) {
    requireActor(actor);
    existing(tenant, id);
    requireSignInAfter(tenant, id, null);
    store.discard(tenant, actor, id);
    vault.discard(tenant, id);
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
    }

    SignInOptions.Provider signInOption() {
      return new SignInOptions.Provider(configuration.displayName(), enabled, tested);
    }
  }

  /** Tenant-scoped storage; implementations must never return another tenant's rows. */
  public interface Store {
    List<Provider> list(UUID tenant);

    Optional<Provider> find(UUID tenant, UUID id);

    /**
     * Stores the provider and appends an audit record of the action with the before and after
     * values in one transaction: either both are written or neither is.
     */
    void save(UUID tenant, UUID actor, String action, Provider provider);

    /** Removes the provider and audits PROVIDER_DELETED in one transaction; no-op if absent. */
    void discard(UUID tenant, UUID actor, UUID id);
  }

  /** Encrypted secret storage; it has no read operation for the API. */
  public interface SecretVault {
    void keep(UUID tenant, UUID actor, UUID provider, ClientSecret secret);

    void discard(UUID tenant, UUID provider);

    /** False when no encryption key is configured; providers are then not created at all. */
    default boolean ready() {
      return true;
    }
  }

  @FunctionalInterface
  public interface SignInSettings {
    SignInOptions.Settings read(UUID tenant);
  }

  public static final class NotFound extends RuntimeException {
    public NotFound() {
      super("The identity provider was not found");
    }
  }

  public static final class SecretsUnavailable extends IllegalStateException {
    public SecretsUnavailable() {
      super("Single sign-on providers cannot be added until secret storage is configured");
    }
  }

  public static final class NotTested extends IllegalStateException {
    public NotTested() {
      super("Test this provider successfully before enabling it");
    }
  }
}
