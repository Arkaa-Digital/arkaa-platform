package com.arkaa.audit.adapter.persistence;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import java.util.List;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;

public class AuditIntegrityJob {
  public interface Scope {
    Iterable<TenantContext> tenants();

    UUID actorId();

    void chainBroken(TenantContext tenant, List<UUID> brokenRows);
  }

  private final AuditLog log;
  private final Scope scope;

  public AuditIntegrityJob(AuditLog log, Scope scope) {
    this.log = log;
    this.scope = scope;
  }

  @Scheduled(cron = "${arkaa.audit.integrity-cron:0 0 2 * * *}", zone = "UTC")
  public void verify() {
    for (var tenant : scope.tenants()) {
      PersistenceContext.run(
          tenant,
          scope.actorId(),
          () -> {
            var broken = log.brokenRows();
            if (!broken.isEmpty()) {
              scope.chainBroken(tenant, List.copyOf(broken));
            }
          });
    }
  }
}
