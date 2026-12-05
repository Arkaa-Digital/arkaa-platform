package com.arkaa.kernel.domain;

import java.util.Objects;
import java.util.UUID;

public record PatientRef(UUID id) {
  public PatientRef {
    Objects.requireNonNull(id, "id");
  }
}
