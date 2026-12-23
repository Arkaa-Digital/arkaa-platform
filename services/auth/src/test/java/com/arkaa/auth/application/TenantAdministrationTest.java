package com.arkaa.auth.application;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TenantAdministrationTest {
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID OTHER_TENANT = new UUID(0, 2);
  private static final UUID FIRST = new UUID(0, 3);
  private static final UUID SECOND = new UUID(0, 4);
  private static final UUID USER = new UUID(0, 5);

  private final Map<UUID, Set<String>> granted = new HashMap<>();
  private List<UUID> assigned = List.of(FIRST, SECOND);
  private boolean identityEnabled = true;
  private boolean accountEnabled = true;

  private final TenantAdministration administration =
      new TenantAdministration(
          (tenant, user) -> TENANT.equals(tenant) && USER.equals(user) ? assigned : List.of(),
          new EffectivePermissions(
              (tenant, facility, user) ->
                  TENANT.equals(tenant) && USER.equals(user) && granted.containsKey(facility)
                      ? Optional.of(
                          new EffectivePermissions.Account(
                              accountEnabled,
                              List.of(
                                  new EffectivePermissions.Grant(
                                      facility, true, granted.get(facility)))))
                      : Optional.empty(),
              (tenant, user) -> identityEnabled));

  @Test
  void permissionHeldAtEveryAssignedFacilityIsTenantWide() {
    granted.put(FIRST, Set.of(TenantAdministration.READ));
    granted.put(SECOND, Set.of(TenantAdministration.READ, TenantAdministration.MANAGE));

    assertTrue(administration.holds(TENANT, USER, TenantAdministration.READ));
    assertFalse(administration.holds(TENANT, USER, TenantAdministration.MANAGE));
  }

  @Test
  void permissionMissingAtOneFacilityIsRefused() {
    granted.put(FIRST, Set.of(TenantAdministration.MANAGE));

    assertFalse(administration.holds(TENANT, USER, TenantAdministration.MANAGE));
  }

  @Test
  void userWithoutFacilitiesIsRefused() {
    assigned = List.of();

    assertFalse(administration.holds(TENANT, USER, TenantAdministration.READ));
  }

  @Test
  void anotherTenantIsRefused() {
    granted.put(FIRST, Set.of(TenantAdministration.READ));
    granted.put(SECOND, Set.of(TenantAdministration.READ));

    assertFalse(administration.holds(OTHER_TENANT, USER, TenantAdministration.READ));
  }

  @Test
  void disabledIdentityOrAccountIsRefused() {
    granted.put(FIRST, Set.of(TenantAdministration.READ));
    granted.put(SECOND, Set.of(TenantAdministration.READ));
    identityEnabled = false;

    assertFalse(administration.holds(TENANT, USER, TenantAdministration.READ));

    identityEnabled = true;
    accountEnabled = false;

    assertFalse(administration.holds(TENANT, USER, TenantAdministration.READ));
  }

  @Test
  void managePermissionDoesNotImplyRead() {
    granted.put(FIRST, Set.of(TenantAdministration.MANAGE));
    granted.put(SECOND, Set.of(TenantAdministration.MANAGE));

    assertTrue(administration.holds(TENANT, USER, TenantAdministration.MANAGE));
    assertFalse(administration.holds(TENANT, USER, TenantAdministration.READ));
  }
}
