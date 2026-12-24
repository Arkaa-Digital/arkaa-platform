package com.arkaa.auth.application;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Facility names known to auth for the session bootstrap; read within one tenant only. */
@FunctionalInterface
public interface FacilityLabels {
  /**
   * Returns the known labels of the given facilities of the tenant; unknown facilities are absent.
   */
  Map<UUID, Label> labels(UUID tenant, Collection<UUID> facilities);

  /** A facility name and whether the facility is active. */
  record Label(String name, boolean active) {}
}
