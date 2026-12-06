package com.arkaa.platform.security;

import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;

public record RequestDataScope(
    TenantContext tenant,
    FacilityContext facility,
    UUID actorId,
    UUID departmentId,
    Map<String, Scope> permissions) {
  static final ScopedValue<RequestDataScope> CURRENT = ScopedValue.newInstance();

  public enum Scope {
    OWN,
    DEPARTMENT,
    FACILITY,
    TENANT
  }

  public RequestDataScope {
    permissions = Map.copyOf(permissions);
  }

  public static RequestDataScope require() {
    return CURRENT.orElseThrow(() -> new AccessDeniedException("No authenticated data scope"));
  }

  public boolean hasPermission(String permission) {
    return permissions.containsKey(permission);
  }

  /** Checks scope against trusted record attributes supplied by the owning service. */
  public void requireAccess(
      String permission,
      UUID recordTenant,
      UUID recordFacility,
      UUID recordDepartment,
      UUID recordOwner) {
    var scope = permissions.get(permission);
    if (scope == null || !tenant.tenantId().equals(recordTenant)) {
      throw new AccessDeniedException("Record outside the permitted data scope");
    }
    boolean sameFacility = facility.facilityId().equals(recordFacility);
    boolean allowed =
        switch (scope) {
          case OWN -> sameFacility && actorId.equals(recordOwner);
          case DEPARTMENT ->
              sameFacility && departmentId != null && departmentId.equals(recordDepartment);
          case FACILITY -> sameFacility;
          case TENANT -> true;
        };
    if (!allowed) {
      throw new AccessDeniedException("Record outside the permitted data scope");
    }
  }
}
