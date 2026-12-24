package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.application.FacilityLabelEvents.LabelEvent;
import com.arkaa.platform.events.EventEnvelope;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FacilityLabelEventsTest {
  private final UUID tenant = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private final ArrayList<LabelEvent> recorded = new ArrayList<>();
  private final FacilityLabelEvents events = new FacilityLabelEvents(event -> recorded.add(event));

  @Test
  void recordsCreatedUpdatedAndDeactivatedFacilities() {
    assertTrue(events.apply(event("organisation.facility.created.v1", data(true))));
    assertTrue(events.apply(event("organisation.facility.updated.v1", data(true))));
    assertTrue(events.apply(event("organisation.facility.deactivated.v1", data(true))));
    assertEquals(3, recorded.size());
    var first = recorded.getFirst();
    assertEquals(tenant, first.tenantId());
    assertEquals(facility, first.facilityId());
    assertEquals("DH", first.code());
    assertEquals("Demo Hospital", first.name());
    assertTrue(first.active());
    assertFalse(recorded.getLast().active());
  }

  @Test
  void ignoresOtherEventsAndRefusesMalformedLabels() {
    assertFalse(events.apply(event("pat.patient.registered.v1", Map.of())));
    var wrongSubject =
        new EventEnvelope(
            UUID.randomUUID(),
            URI.create("/organisation"),
            "organisation.facility.created.v1",
            Instant.now(),
            tenant,
            facility,
            UUID.randomUUID(),
            "0".repeat(31) + "1",
            UUID.randomUUID().toString(),
            data(true));
    assertThrows(IllegalArgumentException.class, () -> events.apply(wrongSubject));
    for (var field : new String[] {"code", "name", "active"}) {
      // one label field missing is malformed; all three missing is an older event
      var broken = new HashMap<>(data(true));
      broken.remove(field);
      assertThrows(
          IllegalArgumentException.class,
          () -> events.apply(event("organisation.facility.updated.v1", broken)));
    }
    var blank = new HashMap<>(data(true));
    blank.put("name", " ");
    assertThrows(
        IllegalArgumentException.class,
        () -> events.apply(event("organisation.facility.updated.v1", blank)));
    var badCode = new HashMap<>(data(true));
    badCode.put("code", "dh lower");
    assertThrows(
        IllegalArgumentException.class,
        () -> events.apply(event("organisation.facility.updated.v1", badCode)));
    assertEquals(0, recorded.size());
  }

  @Test
  void recordsOlderEventsWithoutLabelInTheInboxOnly() {
    for (var type :
        new String[] {
          "organisation.facility.created.v1",
          "organisation.facility.updated.v1",
          "organisation.facility.deactivated.v1"
        }) {
      assertTrue(events.apply(event(type, Map.of("facilityId", facility.toString()))));
    }
    assertEquals(3, recorded.size());
    for (var older : recorded) {
      assertFalse(older.labelled());
      assertEquals(facility, older.facilityId());
      assertEquals(tenant, older.tenantId());
    }
  }

  private Map<String, Object> data(boolean active) {
    return Map.of(
        "facilityId", facility.toString(), "code", "DH", "name", "Demo Hospital", "active", active);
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
