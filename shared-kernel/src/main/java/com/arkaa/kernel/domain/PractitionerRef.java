package com.arkaa.kernel.domain;

import java.util.Objects;
import java.util.UUID;

public record PractitionerRef(UUID id) {
  public PractitionerRef {
    Objects.requireNonNull(id, "id");
  }
}
