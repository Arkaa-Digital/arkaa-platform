package com.arkaa.audit.application;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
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
    String reason,
    Details details) {

  @com.fasterxml.jackson.annotation.JsonProperty("source")
  public String source() {
    return after.getOrDefault(
        "_source", details.actorType() == ActorType.SYSTEM ? "SYSTEM" : "API");
  }

  public enum ActorType {
    USER,
    SYSTEM,
    SERVICE,
    SUPPORT,
    AGENT
  }

  public record Details(
      ActorType actorType,
      UUID facilityId,
      UUID patientId,
      String ipAddress,
      String userAgent,
      String traceId) {
    public static final Details USER = new Details(ActorType.USER, null, null, null, null, null);

    public Details {
      Objects.requireNonNull(actorType, "actorType");
    }
  }

  public AuditEvent(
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
    this(
        id,
        tenantId,
        actorId,
        occurredAt,
        module,
        entityType,
        entityId,
        action,
        before,
        after,
        reason,
        Details.USER);
  }

  public AuditEvent {
    details = details == null ? Details.USER : details;
    before = Map.copyOf(before);
    after = Map.copyOf(after);
  }
}
