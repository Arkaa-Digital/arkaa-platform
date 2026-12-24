package com.arkaa.platform.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CloudEventsTest {
  private static final UUID EVENT = UUID.randomUUID();
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final UUID PATIENT = UUID.randomUUID();

  static String event(String id, String specversion, String data) {
    return """
    {"specversion":"%s","id":"%s","source":"/patient","type":"pat.patient.registered.v1",
     "time":"2026-12-24T03:00:00Z","subject":"%s",
     "data":{"eventId":"%s","occurredAt":"2026-12-24T03:00:00Z","tenantId":"%s",
             "facilityId":"%s","actorId":"%s","traceId":"0af7651916cd43dd8448eb211c80319c",
             "data":%s}}
    """
        .formatted(specversion, id, PATIENT, EVENT, TENANT, FACILITY, ACTOR, data);
  }

  @Test
  void readsTheRelayedEnvelope() {
    var event =
        CloudEvents.read(event(EVENT.toString(), "1.0", "{\"patientId\":\"" + PATIENT + "\"}"));

    assertEquals(EVENT, event.eventId());
    assertEquals("pat.patient.registered.v1", event.type());
    assertEquals(Instant.parse("2026-12-24T03:00:00Z"), event.occurredAt());
    assertEquals(TENANT, event.tenantId());
    assertEquals(FACILITY, event.facilityId());
    assertEquals(ACTOR, event.actorId());
    assertEquals(PATIENT.toString(), event.subject());
    assertEquals(PATIENT, CloudEvents.dataId(event, "patientId"));
  }

  @Test
  void refusesIncompleteOrInconsistentEvents() {
    String data = "{\"patientId\":\"" + PATIENT + "\"}";
    refused("not json");
    refused(event(EVENT.toString(), "0.3", data));
    refused(event(UUID.randomUUID().toString(), "1.0", data));
    refused(event(EVENT.toString(), "1.0", "[]"));
    refused("null");
    refused(event(EVENT.toString(), "1.0", "{\"patientId\":null}"));
    refused("{\"specversion\":\"1.0\",\"id\":\"" + EVENT + "\"}");
    var noPatient = CloudEvents.read(event(EVENT.toString(), "1.0", "{\"patientId\":\"\"}"));
    assertThrows(IllegalArgumentException.class, () -> CloudEvents.dataId(noPatient, "patientId"));
    assertThrows(IllegalArgumentException.class, () -> CloudEvents.dataId(noPatient, "other"));
  }

  private static void refused(String payload) {
    assertThrows(IllegalArgumentException.class, () -> CloudEvents.read(payload));
  }
}
