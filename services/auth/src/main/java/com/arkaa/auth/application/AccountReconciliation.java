package com.arkaa.auth.application;

import com.arkaa.auth.application.EffectivePermissions.IdentityStatus;
import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class AccountReconciliation {
  private final IdentityStatus upstream;
  private final DisableAccount accounts;

  public AccountReconciliation(IdentityStatus upstream, DisableAccount accounts) {
    this.upstream = Objects.requireNonNull(upstream);
    this.accounts = Objects.requireNonNull(accounts);
  }

  public Result reconcile(UUID tenant, Collection<UUID> activeSubjects) {
    int disabled = 0;
    int unavailable = 0;
    for (var subject : Set.copyOf(activeSubjects)) {
      boolean enabled;
      try {
        enabled = upstream.enabled(tenant, subject);
      } catch (IdentityUnavailable ex) {
        unavailable++;
        continue;
      }
      if (!enabled) {
        accounts.disable(tenant, subject);
        disabled++;
      }
    }
    return new Result(disabled, unavailable);
  }

  @FunctionalInterface
  public interface DisableAccount {
    void disable(UUID tenant, UUID subject);
  }

  public record Result(int disabled, int unavailable) {}
}
