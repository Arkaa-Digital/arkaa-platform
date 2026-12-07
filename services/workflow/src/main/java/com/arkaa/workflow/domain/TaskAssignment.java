package com.arkaa.workflow.domain;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record TaskAssignment(UUID tenantId, UUID userId, String roleCode) {
  public TaskAssignment {
    Objects.requireNonNull(tenantId, "tenantId");
    if ((userId == null) == (roleCode == null) || (roleCode != null && roleCode.isBlank())) {
      throw new IllegalArgumentException("A task must name one user or one role");
    }
  }

  /** Roles are supplied by the caller's effective grants for the task's scope. */
  public boolean visibleTo(UUID callerTenant, UUID callerUser, Set<String> callerRoles) {
    if (!tenantId.equals(callerTenant) || callerUser == null) {
      return false;
    }
    return userId != null ? userId.equals(callerUser) : callerRoles.contains(roleCode);
  }

  public boolean canApprove(
      UUID callerTenant, UUID callerUser, Set<String> callerRoles, UUID requester) {
    return requester != null
        && !requester.equals(callerUser)
        && visibleTo(callerTenant, callerUser, callerRoles);
  }
}
