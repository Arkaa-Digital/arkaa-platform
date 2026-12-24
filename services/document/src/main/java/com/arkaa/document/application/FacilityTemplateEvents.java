package com.arkaa.document.application;

import com.arkaa.document.application.DocumentService.Template;
import com.arkaa.platform.events.CloudEvents;
import com.arkaa.platform.events.EventEnvelope;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * PAT-101 (AC-PAT1-11): writes the default registration card and slip into a facility's own
 * templates when an active organisation facility event arrives. Templates stay tenant-owned; a
 * deactivated facility, or an event that does not say the facility is active, gets none.
 */
public final class FacilityTemplateEvents {
  /** Inbox consumer name; the inbox is keyed by consumer and event id. */
  public static final String CONSUMER = "document.facility-template";

  /** The document service's own actor for templates it writes; audited as such. */
  public static final UUID SYSTEM_ACTOR =
      UUID.nameUUIDFromBytes("arkaa:document_service:system".getBytes(StandardCharsets.UTF_8));

  private static final String DEACTIVATED = "organisation.facility.deactivated.v1";
  private static final Set<String> TYPES =
      Set.of("organisation.facility.created.v1", "organisation.facility.updated.v1", DEACTIVATED);

  private final Repository records;

  public FacilityTemplateEvents(Repository records) {
    this.records = records;
  }

  /**
   * Applies one event. Other event types are ignored.
   *
   * @return true when the event was recorded now
   * @throws IllegalArgumentException when the event subject does not match its facility
   */
  public boolean apply(EventEnvelope event) {
    if (!TYPES.contains(event.type())) {
      return false;
    }
    UUID facility = CloudEvents.dataId(event, "facilityId");
    if (!facility.toString().equals(event.subject())) {
      throw new IllegalArgumentException("Event subject does not match the facility");
    }
    boolean active =
        !DEACTIVATED.equals(event.type()) && Boolean.TRUE.equals(event.data().get("active"));
    List<Template> templates =
        active
            ? DefaultTemplates.all().stream().map(d -> d.forFacility(facility)).toList()
            : List.of();
    return records.seed(new Seed(event.eventId(), event.tenantId(), facility, templates));
  }

  /** Writes the facility's default templates on behalf of the consumer, once per event id. */
  @FunctionalInterface
  public interface Repository {
    /**
     * Records the event and writes each template the facility does not have yet (same code and
     * language), in one transaction; existing templates are never changed.
     *
     * @return false when the event was already applied
     */
    boolean seed(Seed seed);
  }

  /** One facility event reduced to the templates to write; empty for inactive facilities. */
  public record Seed(UUID eventId, UUID tenantId, UUID facilityId, List<Template> templates) {
    public Seed {
      templates = List.copyOf(templates);
    }
  }
}
