package com.arkaa.platform.events;

import com.arkaa.platform.persistence.PersistenceContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

final class EventTransactions {
  private EventTransactions() {}

  static PersistenceContext require() {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Event operation requires an active transaction");
    }
    return PersistenceContext.require();
  }

  static PersistenceContext require(EventEnvelope event) {
    var context = require();
    if (!context.tenant().tenantId().equals(event.tenantId())
        || !context.actorId().equals(event.actorId())) {
      throw new IllegalArgumentException("Event tenant and actor must match the transaction");
    }
    return context;
  }

  static String schema(String schema) {
    if (!schema.matches("[a-z][a-z0-9]{0,55}_?service")) {
      throw new IllegalArgumentException("Expected a service schema name");
    }
    return schema;
  }
}
