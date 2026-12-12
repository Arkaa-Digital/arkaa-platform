package com.arkaa.workflow.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Routing for the documented sample. Tenant approval policies are configured separately. */
public final class DiscountApprovalTemplate {
  private static final BigDecimal AUTOMATIC_LIMIT = BigDecimal.TEN;
  private static final BigDecimal BILLING_MANAGER_LIMIT = BigDecimal.valueOf(25);
  private static final BigDecimal MAXIMUM_PERCENT = BigDecimal.valueOf(100);
  private static final Duration TIMEOUT = Duration.ofHours(2);

  private DiscountApprovalTemplate() {}

  public enum Role {
    BILLING_MANAGER,
    MEDICAL_SUPERINTENDENT
  }

  public record Route(Role role, Instant dueAt) {}

  public static Route route(BigDecimal discountPercent, Instant startedAt) {
    Objects.requireNonNull(discountPercent, "discountPercent");
    Objects.requireNonNull(startedAt, "startedAt");
    if (discountPercent.signum() < 0 || discountPercent.compareTo(MAXIMUM_PERCENT) > 0) {
      throw new IllegalArgumentException("Discount percentage must be between 0 and 100");
    }
    if (discountPercent.compareTo(AUTOMATIC_LIMIT) <= 0) {
      return new Route(null, null);
    }
    Role role =
        discountPercent.compareTo(BILLING_MANAGER_LIMIT) <= 0
            ? Role.BILLING_MANAGER
            : Role.MEDICAL_SUPERINTENDENT;
    return new Route(role, startedAt.plus(TIMEOUT));
  }
}
