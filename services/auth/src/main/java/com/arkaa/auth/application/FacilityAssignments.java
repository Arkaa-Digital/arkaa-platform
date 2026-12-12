package com.arkaa.auth.application;

import java.util.List;
import java.util.UUID;

@FunctionalInterface
public interface FacilityAssignments {
  List<UUID> assigned(UUID tenant, UUID subject);
}
