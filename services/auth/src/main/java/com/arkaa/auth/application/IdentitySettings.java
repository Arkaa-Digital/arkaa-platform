package com.arkaa.auth.application;

import com.arkaa.auth.domain.PasswordPolicy;
import com.arkaa.auth.domain.SignInOptions;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Reads and changes the sign-in settings of one tenant; every accepted change is audited. */
public final class IdentitySettings {
  private final Store store;
  private final Audit audit;

  public IdentitySettings(Store store, Audit audit) {
    this.store = Objects.requireNonNull(store);
    this.audit = Objects.requireNonNull(audit);
  }

  public Settings read(UUID tenant) {
    return store.find(Objects.requireNonNull(tenant)).orElseGet(Settings::defaults);
  }

  public Settings update(UUID tenant, UUID actor, Settings change) {
    Objects.requireNonNull(actor, "An audit actor is required");
    change.passwordPolicy().requireAtLeastAsStrictAs(PasswordPolicy.defaults());
    SignInOptions.validate(change.signIn(), store.providers(tenant));
    var before = read(tenant);
    store.save(tenant, actor, change);
    audit.record(tenant, actor, before, change);
    return change;
  }

  public record Settings(
      SignInOptions.Settings signIn, PasswordPolicy passwordPolicy, int sessionIdleTimeoutMinutes) {
    public Settings {
      if (signIn == null || passwordPolicy == null) {
        throw new IllegalArgumentException("Sign-in options and a password policy are required");
      }
      if (sessionIdleTimeoutMinutes < 5 || sessionIdleTimeoutMinutes > 480) {
        throw new IllegalArgumentException("The session idle timeout must be 5 to 480 minutes");
      }
    }

    public static Settings defaults() {
      return new Settings(SignInOptions.Settings.defaults(), PasswordPolicy.defaults(), 30);
    }
  }

  /** Tenant-scoped storage; implementations must never return another tenant's rows. */
  public interface Store {
    Optional<Settings> find(UUID tenant);

    List<SignInOptions.Provider> providers(UUID tenant);

    void save(UUID tenant, UUID actor, Settings settings);
  }

  @FunctionalInterface
  public interface Audit {
    void record(UUID tenant, UUID actor, Settings before, Settings after);
  }
}
