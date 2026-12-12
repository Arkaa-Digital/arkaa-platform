package com.arkaa.audit.adapter.persistence;

import java.sql.Date;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.scheduling.annotation.Scheduled;

/** Register with a data source that has the migration role. */
public final class AuditPartitionProvisioner {
  private final JdbcOperations migrations;

  public AuditPartitionProvisioner(JdbcOperations migrations) {
    this.migrations = migrations;
  }

  @Scheduled(cron = "${arkaa.audit.partition-cron:0 15 1 * * *}", zone = "UTC")
  public void provision() {
    var current = YearMonth.now(ZoneOffset.UTC);
    for (int offset = 0; offset <= 12; offset++) {
      migrations.update(
          "call audit_service.create_month(?)", Date.valueOf(current.plusMonths(offset).atDay(1)));
    }
  }
}
