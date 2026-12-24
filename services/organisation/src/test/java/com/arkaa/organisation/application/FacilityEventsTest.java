package com.arkaa.organisation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.organisation.application.Organisation.Facility;
import com.arkaa.organisation.application.Organisation.FacilityInput;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.persistence.PersistenceContext;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FacilityEventsTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  @Test
  void createdFacilityEventCarriesCodeNameAndStateOnly() {
    var published = new ArrayList<EventEnvelope>();
    var records =
        (Organisation)
            Proxy.newProxyInstance(
                Organisation.class.getClassLoader(),
                new Class<?>[] {Organisation.class},
                (proxy, method, args) -> {
                  if (method.getName().equals("create")) {
                    return new Facility((UUID) args[0], (FacilityInput) args[1], "ACTIVE", null, 0);
                  }
                  throw new UnsupportedOperationException(method.getName());
                });
    var administration =
        new OrganisationAdministration(
            records,
            published::add,
            Clock.fixed(Instant.parse("2026-12-24T10:00:00Z"), ZoneOffset.UTC));
    var input =
        new FacilityInput("DH", "Demo Hospital", "HOSPITAL", Map.of(), "29", "Asia/Kolkata", null);

    PersistenceContext.run(
        new TenantContext(TENANT),
        ACTOR,
        () -> {
          var facility = administration.create(input, "sample-key", null);
          assertEquals(1, published.size());
          var event = published.getFirst();
          assertEquals("organisation.facility.created.v1", event.type());
          assertEquals(
              Map.of(
                  "facilityId",
                  facility.id(),
                  "code",
                  "DH",
                  "name",
                  "Demo Hospital",
                  "active",
                  true),
              event.data());
        });
  }

  @Test
  void republishesEveryFacilityOnceWithItsCurrentState() {
    var published = new ArrayList<EventEnvelope>();
    var claims = new ArrayList<String>();
    var cursors = new ArrayList<String>();
    var records =
        (Organisation)
            Proxy.newProxyInstance(
                Organisation.class.getClassLoader(),
                new Class<?>[] {Organisation.class},
                (proxy, method, args) ->
                    switch (method.getName()) {
                      case "claimBackfill" -> {
                        claims.add((String) args[0]);
                        yield claims.size() == 1;
                      }
                      case "search" -> {
                        cursors.add((String) args[1]);
                        yield cursors.size() == 1 ? page(201, 0) : page(1, 201);
                      }
                      default -> throw new UnsupportedOperationException(method.getName());
                    });
    var administration =
        new OrganisationAdministration(
            records,
            published::add,
            Clock.fixed(Instant.parse("2026-12-24T10:00:00Z"), ZoneOffset.UTC));

    PersistenceContext.run(
        new TenantContext(TENANT),
        ACTOR,
        () -> {
          assertEquals(202, administration.republishFacilityLabels());
          assertEquals(0, administration.republishFacilityLabels());
        });

    assertEquals(List.of("facility-labels-v1", "facility-labels-v1"), claims);
    assertEquals(List.of("", "F0200"), cursors);
    assertEquals(202, published.size());
    assertTrue(
        published.stream().allMatch(e -> e.type().equals("organisation.facility.updated.v1")));
    var last = published.getLast().data();
    assertEquals("F0201", last.get("code"));
    assertEquals(false, last.get("active"));
    assertEquals(true, published.getFirst().data().get("active"));
  }

  private static List<Facility> page(int size, int from) {
    var facilities = new ArrayList<Facility>();
    for (var index = from; index < from + size; index++) {
      var code = "F%04d".formatted(index);
      var input =
          new FacilityInput(
              code, "Facility " + index, "CLINIC", Map.of(), "29", "Asia/Kolkata", null);
      var status = index == 201 ? "INACTIVE" : "ACTIVE";
      facilities.add(new Facility(UUID.randomUUID(), input, status, null, 0));
    }
    return facilities;
  }
}
