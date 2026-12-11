package com.arkaa.auth.application;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public final class EffectivePermissions {
  private final AccountLookup accounts;
  private final IdentityStatus identities;

  public EffectivePermissions(AccountLookup accounts, IdentityStatus identities) {
    this.accounts = Objects.requireNonNull(accounts);
    this.identities = Objects.requireNonNull(identities);
  }

  public Optional<Set<String>> resolve(UUID tenant, UUID facility, UUID user) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(facility);
    Objects.requireNonNull(user);
    return accounts
        .find(tenant, facility, user)
        .filter(Account::enabled)
        .map(account ->
            account.grants().stream()
                .filter(grant -> grant.active() && grant.facility().equals(facility))
                .flatMap(grant -> grant.permissions().stream())
                .filter(permission -> !permission.startsWith("SA."))
                .collect(Collectors.toUnmodifiableSet()))
        .filter(permissions -> !permissions.isEmpty())
        .filter(permissions -> identityEnabled(tenant, user));
  }

  private boolean identityEnabled(UUID tenant, UUID user) {
    try {
      return identities.enabled(tenant, user);
    } catch (IdentityUnavailable ex) {
      return false;
    }
  }

  @FunctionalInterface
  public interface AccountLookup {
    Optional<Account> find(UUID tenant, UUID facility, UUID user);
  }

  @FunctionalInterface
  public interface IdentityStatus {
    boolean enabled(UUID tenant, UUID user);
  }

  public static final class IdentityUnavailable extends RuntimeException {
    public IdentityUnavailable() {
      super("Identity status unavailable");
    }
  }

  public record Account(boolean enabled, List<Grant> grants) {
    public Account {
      grants = List.copyOf(grants);
    }
  }

  public record Grant(UUID facility, boolean active, Set<String> permissions) {
    public Grant {
      Objects.requireNonNull(facility);
      permissions = Set.copyOf(permissions);
    }
  }
}
