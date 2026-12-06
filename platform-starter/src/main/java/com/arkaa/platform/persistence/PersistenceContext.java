package com.arkaa.platform.persistence;

import com.arkaa.kernel.domain.TenantContext;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public record PersistenceContext(TenantContext tenant, UUID actorId) {
  private static final ScopedValue<PersistenceContext> CURRENT = ScopedValue.newInstance();

  public PersistenceContext {
    Objects.requireNonNull(tenant, "tenant");
    Objects.requireNonNull(actorId, "actorId");
  }

  public static void run(TenantContext tenant, UUID actorId, Runnable action) {
    call(
        tenant,
        actorId,
        () -> {
          action.run();
          return null;
        });
  }

  public static <T, E extends Throwable> T call(
      TenantContext tenant, UUID actorId, ScopedValue.CallableOp<T, E> action) throws E {
    var context = new PersistenceContext(tenant, actorId);
    if (TransactionSynchronizationManager.isActualTransactionActive()
        && (!CURRENT.isBound() || !CURRENT.get().equals(context))) {
      throw new IllegalStateException("Set the persistence context before starting a transaction");
    }
    return ScopedValue.where(CURRENT, context).call(action);
  }

  public static PersistenceContext require() {
    return CURRENT.orElseThrow(() -> new IllegalStateException("Persistence context is missing"));
  }
}
