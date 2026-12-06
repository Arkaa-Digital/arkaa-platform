package com.arkaa.platform.events;

import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

public record EventEnvelope(
    UUID eventId,
    URI source,
    String type,
    Instant occurredAt,
    UUID tenantId,
    UUID facilityId,
    UUID actorId,
    String traceId,
    String subject,
    Map<String, Object> data) {

  private static final Pattern TYPE =
      Pattern.compile("[a-z]+\\.[a-z][a-z0-9-]*\\.[a-z][a-z0-9-]*\\.v[1-9][0-9]*");

  public EventEnvelope {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(occurredAt, "occurredAt");
    Objects.requireNonNull(tenantId, "tenantId");
    Objects.requireNonNull(facilityId, "facilityId");
    Objects.requireNonNull(actorId, "actorId");
    if (type == null
        || !TYPE.matcher(type).matches()
        || source.toString().isBlank()
        || traceId == null
        || traceId.isBlank()
        || subject == null
        || subject.isBlank()) {
      throw new IllegalArgumentException("Invalid event metadata");
    }
    data = Map.copyOf(data);
  }
}
