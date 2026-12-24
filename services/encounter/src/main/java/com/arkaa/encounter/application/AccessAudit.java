package com.arkaa.encounter.application;

import java.util.Map;
import java.util.UUID;

/** Port for the access and change audit; records identifiers and status only. */
public interface AccessAudit {
  /** The audited record: type, identifiers and the request trace. */
  record Subject(String type, UUID id, UUID facility, UUID patient, String trace) {}

  /** Records the action in the caller's transaction. */
  void record(
      String action,
      Subject subject,
      Map<String, String> before,
      Map<String, String> after,
      String reason);
}
