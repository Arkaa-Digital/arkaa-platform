package com.arkaa.patient.application;

import com.arkaa.platform.events.CloudEvents;
import com.arkaa.platform.events.EventEnvelope;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Keeps the facility label table from organisation facility events. */
public final class FacilityLabelEvents {
  /** Inbox consumer name; the inbox is keyed by consumer and event id. */
  public static final String CONSUMER = "patient.facility-label";

  private static final String DEACTIVATED = "organisation.facility.deactivated.v1";
  private static final Set<String> TYPES =
      Set.of("organisation.facility.created.v1", "organisation.facility.updated.v1", DEACTIVATED);

  private final Repository records;

  public FacilityLabelEvents(Repository records) {
    this.records = records;
  }

  /**
   * Applies one event. Other event types are ignored. An event published before facility events
   * carried a label (no code, name or active) is recorded in the inbox and changes no label.
   *
   * @return true when the event was recorded now
   * @throws IllegalArgumentException when the event does not carry a valid facility label
   */
  public boolean apply(EventEnvelope event) {
    if (!TYPES.contains(event.type())) {
      return false;
    }
    UUID facility = CloudEvents.dataId(event, "facilityId");
    if (!facility.toString().equals(event.subject())) {
      throw new IllegalArgumentException("Event subject does not match the facility");
    }
    var data = event.data();
    if (!data.containsKey("code") && !data.containsKey("name") && !data.containsKey("active")) {
      return records.record(
          new LabelEvent(
              event.eventId(),
              event.tenantId(),
              facility,
              null,
              null,
              false,
              event.occurredAt(),
              event.actorId()));
    }
    var code = event.data().get("code");
    var name = event.data().get("name");
    var active = event.data().get("active");
    if (!(code instanceof String text) || !text.matches("[A-Z0-9_-]{1,20}")) {
      throw new IllegalArgumentException("Facility code is missing or invalid");
    }
    if (!(name instanceof String label) || label.isBlank() || label.length() > 200) {
      throw new IllegalArgumentException("Facility name is missing or invalid");
    }
    if (!(active instanceof Boolean state)) {
      throw new IllegalArgumentException("Facility state is missing");
    }
    return records.record(
        new LabelEvent(
            event.eventId(),
            event.tenantId(),
            facility,
            text,
            label.strip(),
            state && !DEACTIVATED.equals(event.type()),
            event.occurredAt(),
            event.actorId()));
  }

  /** Writes the facility label table on behalf of the consumer, once per event id. */
  @FunctionalInterface
  public interface Repository {
    /**
     * Records one label in one transaction; an older event never overwrites a newer label, and an
     * inactive label is never made active again.
     *
     * @return false when the event was already applied
     */
    boolean record(LabelEvent event);
  }

  /**
   * One facility event reduced to what the patient service keeps. Code and name are null for an
   * event published before facility events carried a label; such an event changes no label.
   */
  public record LabelEvent(
      UUID eventId,
      UUID tenantId,
      UUID facilityId,
      String code,
      String name,
      boolean active,
      Instant occurredAt,
      UUID actorId) {
    /** True when the event carries a label to keep. */
    public boolean labelled() {
      return code != null && name != null;
    }
  }
}
