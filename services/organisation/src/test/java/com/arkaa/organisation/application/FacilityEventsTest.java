package com.arkaa.organisation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
