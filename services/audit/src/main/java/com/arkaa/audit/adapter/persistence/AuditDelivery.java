package com.arkaa.audit.adapter.persistence;

import com.arkaa.platform.persistence.PersistenceContext;
import java.util.List;
import org.springframework.scheduling.annotation.Scheduled;

public record AuditDelivery(
    AuditRelay relay, AuditIntegrityJob.Scope scope, List<String> producers) {
  public AuditDelivery {
    producers = List.copyOf(producers);
  }

  @Scheduled(fixedDelayString = "${arkaa.audit.delivery-delay:5000}")
  public void deliver() {
    for (var tenant : scope.tenants()) {
      PersistenceContext.run(tenant, scope.actorId(), () -> producers.forEach(relay::drain));
    }
  }
}
