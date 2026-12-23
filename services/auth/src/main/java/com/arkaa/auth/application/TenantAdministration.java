package com.arkaa.auth.application;

import java.util.Objects;
import java.util.UUID;

/**
 * Decides whether a user holds a tenant-wide administration permission. A permission is tenant-wide
 * only when an active grant gives it at every facility the user is assigned to; a user without
 * facilities, with a disabled account or identity, or of another tenant holds nothing. Permissions
 * do not imply one another.
 */
public final class TenantAdministration {
  public static final String READ = "ADMIN.IDENTITY.READ";
  public static final String MANAGE = "ADMIN.IDENTITY.MANAGE";

  private final FacilityAssignments assignments;
  private final EffectivePermissions permissions;

  public TenantAdministration(FacilityAssignments assignments, EffectivePermissions permissions) {
    this.assignments = Objects.requireNonNull(assignments);
    this.permissions = Objects.requireNonNull(permissions);
  }

  public boolean holds(UUID tenant, UUID user, String permission) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(user);
    Objects.requireNonNull(permission);
    var facilities = assignments.assigned(tenant, user);
    if (facilities == null || facilities.isEmpty()) {
      return false;
    }
    for (UUID facility : facilities) {
      var granted = permissions.resolve(tenant, facility, user);
      if (granted.isEmpty() || !granted.orElseThrow().contains(permission)) {
        return false;
      }
    }
    return true;
  }
}
