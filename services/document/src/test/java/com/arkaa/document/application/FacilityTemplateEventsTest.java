package com.arkaa.document.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.document.application.FacilityTemplateEvents.Seed;
import com.arkaa.platform.events.EventEnvelope;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FacilityTemplateEventsTest {
  private final UUID tenant = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private final ArrayList<Seed> seeded = new ArrayList<>();
  private final FacilityTemplateEvents events = new FacilityTemplateEvents(seeded::add);

  @Test
  void seedsTheCardAndSlipForActiveFacilitiesOnly() {
    assertTrue(events.apply(event("organisation.facility.created.v1", data(true))));
    assertTrue(events.apply(event("organisation.facility.updated.v1", data(false))));
    assertTrue(events.apply(event("organisation.facility.deactivated.v1", data(true))));
    assertTrue(
        events.apply(
            event("organisation.facility.updated.v1", Map.of("facilityId", facility.toString()))));
    assertEquals(4, seeded.size());
    var first = seeded.getFirst();
    assertEquals(tenant, first.tenantId());
    assertEquals(facility, first.facilityId());
    assertEquals(
        List.of("PATIENT_CARD", "PATIENT_REG_SLIP"),
        first.templates().stream().map(t -> t.code()).toList());
    first.templates().forEach(t -> assertEquals(facility, t.facility()));
    for (var inactive : seeded.subList(1, 4)) {
      assertTrue(inactive.templates().isEmpty());
    }
  }

  @Test
  void ignoresOtherEventsAndRefusesAMismatchedSubject() {
    assertFalse(events.apply(event("organisation.tenant.updated.v1", data(true))));
    var other = Map.<String, Object>of("facilityId", UUID.randomUUID().toString(), "active", true);
    assertThrows(
        IllegalArgumentException.class,
        () -> events.apply(event("organisation.facility.created.v1", other)));
    assertTrue(seeded.isEmpty());
  }

  private Map<String, Object> data(boolean active) {
    return Map.of("facilityId", facility.toString(), "active", active);
  }

  private EventEnvelope event(String type, Map<String, Object> data) {
    return new EventEnvelope(
        UUID.randomUUID(),
        URI.create("/organisation"),
        type,
        Instant.now(),
        tenant,
        facility,
        UUID.randomUUID(),
        "0".repeat(31) + "1",
        facility.toString(),
        data);
  }
}
