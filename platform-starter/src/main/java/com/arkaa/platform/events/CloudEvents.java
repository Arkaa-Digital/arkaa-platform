package com.arkaa.platform.events;

import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Reads the CloudEvents JSON written by the outbox relay back into an {@link EventEnvelope}. */
public final class CloudEvents {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private CloudEvents() {}

  /**
   * Parses one relayed event.
   *
   * @throws IllegalArgumentException when the payload is not a complete platform event
   */
  public static EventEnvelope read(String payload) {
    try {
      Map<?, ?> root = map(JSON.readValue(payload, Map.class));
      Map<?, ?> envelope = map(root.get("data"));
      if (!"1.0".equals(root.get("specversion"))) {
        throw new IllegalArgumentException("Unsupported event specification version");
      }
      UUID eventId = uuid(envelope.get("eventId"));
      if (!eventId.equals(uuid(root.get("id")))) {
        throw new IllegalArgumentException("Event id does not match the envelope");
      }
      @SuppressWarnings("unchecked")
      Map<String, Object> data = (Map<String, Object>) map(envelope.get("data"));
      if (data.containsKey(null) || data.containsValue(null)) {
        throw new IllegalArgumentException("Event data holds an empty value");
      }
      return new EventEnvelope(
          eventId,
          URI.create(text(root.get("source"))),
          text(root.get("type")),
          Instant.parse(text(envelope.get("occurredAt"))),
          uuid(envelope.get("tenantId")),
          uuid(envelope.get("facilityId")),
          uuid(envelope.get("actorId")),
          text(envelope.get("traceId")),
          text(root.get("subject")),
          data);
    } catch (JacksonException | DateTimeParseException failure) {
      throw new IllegalArgumentException("Malformed event", failure);
    }
  }

  /** Returns the identifier at {@code key} of the event data, or fails if it is missing. */
  public static UUID dataId(EventEnvelope event, String key) {
    return uuid(event.data().get(key));
  }

  private static Map<?, ?> map(Object value) {
    if (value instanceof Map<?, ?> map) {
      return map;
    }
    throw new IllegalArgumentException("Missing event object");
  }

  private static String text(Object value) {
    if (value instanceof String text && !text.isBlank()) {
      return text;
    }
    throw new IllegalArgumentException("Missing event field");
  }

  private static UUID uuid(Object value) {
    return UUID.fromString(text(value));
  }
}
