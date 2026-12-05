package com.arkaa.kernel.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/** Exact monetary amount representable as NUMERIC(14,2). */
public record Money(BigDecimal amount, Currency currency) {
  public Money {
    Objects.requireNonNull(currency, "currency");
    amount = Objects.requireNonNull(amount, "amount").setScale(2, RoundingMode.UNNECESSARY);
    if (amount.precision() > 14) {
      throw new IllegalArgumentException("Amount exceeds NUMERIC(14,2)");
    }
  }
}
