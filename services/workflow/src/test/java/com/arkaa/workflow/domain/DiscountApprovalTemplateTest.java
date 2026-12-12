package com.arkaa.workflow.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class DiscountApprovalTemplateTest {
  private static final Instant START = Instant.parse("2027-01-01T09:00:00Z");

  @Test
  void routesTheDocumentedSampleAtBothThresholds() {
    var automatic = DiscountApprovalTemplate.route(new BigDecimal("10.00"), START);
    assertNull(automatic.role());
    assertNull(automatic.dueAt());

    var billing = DiscountApprovalTemplate.route(new BigDecimal("10.01"), START);
    assertEquals(DiscountApprovalTemplate.Role.BILLING_MANAGER, billing.role());
    assertEquals(START.plusSeconds(7200), billing.dueAt());
    assertEquals(
        billing, DiscountApprovalTemplate.route(new BigDecimal("25.00"), START));

    var superintendent = DiscountApprovalTemplate.route(new BigDecimal("25.01"), START);
    assertEquals(DiscountApprovalTemplate.Role.MEDICAL_SUPERINTENDENT, superintendent.role());
    assertEquals(START.plusSeconds(7200), superintendent.dueAt());
  }

  @Test
  void rejectsOutOfRangePercentages() {
    assertThrows(
        IllegalArgumentException.class,
        () -> DiscountApprovalTemplate.route(new BigDecimal("-0.01"), START));
    assertThrows(
        IllegalArgumentException.class,
        () -> DiscountApprovalTemplate.route(new BigDecimal("100.01"), START));
  }
}
