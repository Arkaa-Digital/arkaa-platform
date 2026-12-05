package com.arkaa.audit.application;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditEvent(
    UUID id,
    UUID tenantId,
    UUID actorId,
    Instant occurredAt,
    String module,
    String entityType,
    UUID entityId,
    String action,
    Map<String, String> before,
    Map<String, String> after,
    String reason) {

  public AuditEvent {
    before = Map.copyOf(before);
    after = Map.copyOf(after);
  }
}
