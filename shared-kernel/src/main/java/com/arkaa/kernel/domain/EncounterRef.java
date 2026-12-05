package com.arkaa.kernel.domain;

import java.util.Objects;
import java.util.UUID;

public record EncounterRef(UUID id) {
  public EncounterRef {
    Objects.requireNonNull(id, "id");
  }
}
