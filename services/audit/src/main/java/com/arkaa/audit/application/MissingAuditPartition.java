package com.arkaa.audit.application;

import java.time.YearMonth;

public final class MissingAuditPartition extends IllegalStateException {
  private final YearMonth month;

  public MissingAuditPartition(YearMonth month, Throwable cause) {
    super("Audit log partition is missing for UTC month " + month, cause);
    this.month = month;
  }

  public YearMonth month() {
    return month;
  }
}
