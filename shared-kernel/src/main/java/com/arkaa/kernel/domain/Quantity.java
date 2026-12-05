package com.arkaa.kernel.domain;

import java.math.BigDecimal;
import java.util.Objects;

public record Quantity(BigDecimal value, String unit) {
  public Quantity {
    Objects.requireNonNull(value, "value");
    if (Objects.requireNonNull(unit, "unit").isBlank()) {
      throw new IllegalArgumentException("Unit must be present");
    }
  }
}
