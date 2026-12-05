package com.arkaa.audit.application;

/** Producer-side port. Persist the event in the caller's transaction before returning. */
@FunctionalInterface
public interface AuditEventSink {
  void publish(AuditEvent event);
}
