package com.arkaa.kernel.domain;

import java.util.Objects;
import java.util.UUID;

public record FacilityContext(UUID facilityId) {
  public FacilityContext {
    Objects.requireNonNull(facilityId, "facilityId");
  }
}
