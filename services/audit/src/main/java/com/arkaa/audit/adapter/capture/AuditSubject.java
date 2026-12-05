package com.arkaa.audit.adapter.capture;

import java.util.Map;
import java.util.UUID;

/** Exposes explicitly selected audit fields and identifiers. */
public interface AuditSubject {
  String auditModule();

  String auditEntityType();

  UUID auditEntityId();

  default Map<String, String> auditPreviousFields() {
    return Map.of();
  }

  default Map<String, String> auditFields() {
    return Map.of();
  }
}
