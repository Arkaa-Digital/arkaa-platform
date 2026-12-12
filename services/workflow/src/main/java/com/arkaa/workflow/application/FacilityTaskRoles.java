package com.arkaa.workflow.application;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@FunctionalInterface
public interface FacilityTaskRoles {
  /** Empty means the authoritative source could not confirm current grants for this scope. */
  Optional<Set<String>> confirmed(UUID tenant, UUID facility, UUID actor);
}
