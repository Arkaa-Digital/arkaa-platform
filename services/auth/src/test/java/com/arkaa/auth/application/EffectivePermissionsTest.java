package com.arkaa.auth.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EffectivePermissionsTest {
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID OTHER_TENANT = new UUID(0, 2);
  private static final UUID FACILITY = new UUID(0, 3);
  private static final UUID OTHER_FACILITY = new UUID(0, 4);
  private static final UUID USER = new UUID(0, 5);
  private static final String VIEW = "TEN.ORG.VIEW";

  @Test
  void returnsOnlyActiveGrantsForTheCurrentFacility() {
    var permissions =
        new EffectivePermissions(
            (tenant, facility, user) ->
                Optional.of(
                    new EffectivePermissions.Account(
                        true,
                        List.of(
                            new EffectivePermissions.Grant(
                                FACILITY, true, Set.of(VIEW, "SA.TENANT.EDIT")),
                            new EffectivePermissions.Grant(
                                OTHER_FACILITY, true, Set.of("TEN.ORG.EDIT")),
                            new EffectivePermissions.Grant(
                                FACILITY, false, Set.of("TEN.ORG.DELETE"))))),
            (tenant, user) -> true);
    assertEquals(Optional.of(Set.of(VIEW)), permissions.resolve(TENANT, FACILITY, USER));
  }

  @Test
  void deniesAnUpstreamOnlyAccountAndAnAccountFromAnotherTenant() {
    var permissions =
        new EffectivePermissions(
            (tenant, facility, user) ->
                tenant.equals(TENANT) ? Optional.of(account(true, FACILITY)) : Optional.empty(),
            (tenant, user) -> true);
    assertTrue(permissions.resolve(OTHER_TENANT, FACILITY, USER).isEmpty());
    assertTrue(permissions.resolve(TENANT, OTHER_FACILITY, USER).isEmpty());
  }

  @Test
  void deniesLocalDisableAndChecksForUpstreamDisableOnEveryRequest() {
    var disabledLocally =
        new EffectivePermissions(
            (tenant, facility, user) -> Optional.of(account(false, FACILITY)),
            (tenant, user) -> true);
    assertTrue(disabledLocally.resolve(TENANT, FACILITY, USER).isEmpty());

    var enabled = new java.util.concurrent.atomic.AtomicBoolean(true);
    var permissions =
        new EffectivePermissions(
            (tenant, facility, user) -> Optional.of(account(true, FACILITY)),
            (tenant, user) -> enabled.get());
    assertEquals(Optional.of(Set.of(VIEW)), permissions.resolve(TENANT, FACILITY, USER));
    enabled.set(false);
    assertTrue(permissions.resolve(TENANT, FACILITY, USER).isEmpty());
  }

  @Test
  void deniesWhenTheIdentityCheckCannotConfirmAccess() {
    var permissions =
        new EffectivePermissions(
            (tenant, facility, user) -> Optional.of(account(true, FACILITY)),
            (tenant, user) -> {
              throw new EffectivePermissions.IdentityUnavailable();
            });
    assertTrue(permissions.resolve(TENANT, FACILITY, USER).isEmpty());
  }

  private static EffectivePermissions.Account account(boolean enabled, UUID facility) {
    return new EffectivePermissions.Account(
        enabled, List.of(new EffectivePermissions.Grant(facility, true, Set.of(VIEW))));
  }
}
