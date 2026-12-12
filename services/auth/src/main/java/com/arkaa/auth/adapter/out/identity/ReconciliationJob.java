package com.arkaa.auth.adapter.out.identity;

import com.arkaa.auth.adapter.out.persistence.PermissionAccounts;
import com.arkaa.auth.application.AccountReconciliation;
import java.lang.System.Logger.Level;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;

public final class ReconciliationJob {
  private static final int PAGE_SIZE = 100;
  private static final UUID FIRST = new UUID(0, 0);
  private static final System.Logger LOG = System.getLogger(ReconciliationJob.class.getName());

  private final AccountReconciliation reconciliation;
  private final PermissionAccounts accounts;
  private final Set<UUID> tenants;

  public ReconciliationJob(
      IdentityDirectory directory, PermissionAccounts accounts, Set<UUID> tenants, UUID actor) {
    this.reconciliation =
        new AccountReconciliation(
            directory, (tenant, subject) -> accounts.disable(tenant, subject, actor));
    this.accounts = accounts;
    this.tenants = Set.copyOf(tenants);
  }

  @Scheduled(fixedDelayString = "${arkaa.auth.identity.reconciliation-interval:PT5M}")
  public void reconcile() {
    for (UUID tenant : tenants) {
      try {
        reconcile(tenant);
      } catch (DataAccessException failure) {
        LOG.log(Level.WARNING, "Identity reconciliation could not read or update tenant state");
      }
    }
  }

  private void reconcile(UUID tenant) {
    var after = FIRST;
    var unavailable = 0;
    while (true) {
      var page = accounts.activeSubjects(tenant, after, PAGE_SIZE);
      unavailable += reconciliation.reconcile(tenant, page).unavailable();
      if (page.size() < PAGE_SIZE) {
        break;
      }
      after = page.getLast();
    }
    if (unavailable > 0) {
      LOG.log(Level.WARNING, "Unable to confirm {0} upstream identity records", unavailable);
    }
  }
}
