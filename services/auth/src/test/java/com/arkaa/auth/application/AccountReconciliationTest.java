package com.arkaa.auth.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountReconciliationTest {
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID DISABLED = new UUID(0, 2);
  private static final UUID ACTIVE = new UUID(0, 3);
  private static final UUID UNAVAILABLE = new UUID(0, 4);

  @Test
  void retainsRecordsAndDisablesOnlyAuthoritativelyDisabledSubjects() {
    var disabled = new ArrayList<UUID>();
    var reconcile =
        new AccountReconciliation(
            (tenant, subject) -> {
              assertEquals(TENANT, tenant);
              if (subject.equals(UNAVAILABLE)) {
                throw new EffectivePermissions.IdentityUnavailable();
              }
              return subject.equals(ACTIVE);
            },
            (tenant, subject) -> {
              assertEquals(TENANT, tenant);
              disabled.add(subject);
            });
    assertEquals(
        new AccountReconciliation.Result(1, 1),
        reconcile.reconcile(TENANT, List.of(DISABLED, ACTIVE, UNAVAILABLE, DISABLED)));
    assertEquals(List.of(DISABLED), disabled);
  }
}
