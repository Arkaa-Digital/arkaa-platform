package com.arkaa.auth.application;

import java.util.List;
import java.util.UUID;

@FunctionalInterface
public interface FacilityRoleGrants {
  List<String> activeRoles(UUID tenant, UUID facility, UUID subject);
}
