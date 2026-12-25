package com.arkaa.document.adapter.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.document.application.FacilityTemplateEvents;
import com.arkaa.document.application.FacilityTemplateEvents.Seed;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FacilityEventListenerTest {
  private final ArrayList<Seed> seeded = new ArrayList<>();
  private final FacilityEventListener listener =
      new FacilityEventListener(new FacilityTemplateEvents(seeded::add));

  @Test
  void seedsTheDefaultTemplatesForAnActiveFacilityEvent() {
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    listener.receive(payload(tenant, facility, true));
    assertEquals(1, seeded.size());
    assertEquals(tenant, seeded.getFirst().tenantId());
    assertEquals(facility, seeded.getFirst().facilityId());
    assertEquals(2, seeded.getFirst().templates().size());
  }

  @Test
  void seedsNoTemplateForAnInactiveFacility() {
    listener.receive(payload(UUID.randomUUID(), UUID.randomUUID(), false));
    assertTrue(seeded.getFirst().templates().isEmpty());
  }

  @Test
  void refusesAMalformedEventSoItGoesToTheDeadLetterTopic() {
    assertThrows(
        IllegalArgumentException.class, () -> listener.receive("{\"specversion\":\"0.3\"}"));
    assertTrue(seeded.isEmpty());
  }

  private static String payload(UUID tenant, UUID facility, boolean active) {
    var id = UUID.randomUUID();
    var envelope =
        "{\"eventId\":\"%s\",\"occurredAt\":\"2026-12-25T10:00:00Z\",\"tenantId\":\"%s\","
                .formatted(id, tenant)
            + "\"facilityId\":\"%s\",\"actorId\":\"%s\",\"traceId\":\"%s\","
                .formatted(facility, UUID.randomUUID(), "0".repeat(31) + "1")
            + "\"data\":{\"facilityId\":\"%s\",\"active\":%s}}".formatted(facility, active);
    return "{\"specversion\":\"1.0\",\"id\":\"%s\",\"source\":\"/organisation\","
            .formatted(id)
        + "\"type\":\"organisation.facility.created.v1\",\"subject\":\"%s\","
            .formatted(facility)
        + "\"data\":"
        + envelope
        + "}";
  }
}
