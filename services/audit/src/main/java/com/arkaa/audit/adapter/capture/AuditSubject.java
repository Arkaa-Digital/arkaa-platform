package com.arkaa.audit.adapter.capture;

import com.arkaa.audit.application.AuditEvent.Details;
import java.util.Map;
import java.util.UUID;

/** Exposes explicitly selected audit fields and identifiers. */
public interface AuditSubject {
  default java.util.Set<String> maskedFields() {
    return java.util.Set.of();
  }

  default String source() {
    return auditDetails().actorType() == com.arkaa.audit.application.AuditEvent.ActorType.SYSTEM
        ? "SYSTEM"
        : "API";
  }

  String auditModule();

  String auditEntityType();

  UUID auditEntityId();

  default Details auditDetails() {
    return Details.USER;
  }

  default Map<String, String> auditPreviousFields() {
    return Map.of();
  }

  default Map<String, String> auditFields() {
    return Map.of();
  }
}
