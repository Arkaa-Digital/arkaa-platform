package com.arkaa.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.order.adapter.in.events.EncounterEventListener;
import com.arkaa.order.adapter.out.persistence.EncounterReferenceStore;
import com.arkaa.order.application.EncounterReferences;
import com.arkaa.platform.events.CloudEvents;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class EncounterReferenceConsumerTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final UUID PATIENT = UUID.randomUUID();

  @Test
  void encounterEvents_keepTheReferenceTableOnceAndInAnyOrder() throws Exception {
    var admin = prepareDatabase();
    String url = DATABASE.getJdbcUrl();
    try (var store = new EncounterReferenceStore(url, "ord_reference", "synthetic")) {
      var references = new EncounterReferences(store);
      var listener = new EncounterEventListener(references);
      UUID open = UUID.randomUUID();
      UUID late = UUID.randomUUID();

      String start = event(UUID.randomUUID(), "started", open, open);
      listener.receive(start);
      assertEquals("OPEN", status(admin, open));
      assertEquals(
          PATIENT,
          admin.queryForObject(
              "select patient_id from order_service.encounter_reference where id = ?",
              UUID.class,
              open));
      assertFalse(references.apply(CloudEvents.read(start)));
      assertEquals(0L, version(admin, open));

      listener.receive(event(UUID.randomUUID(), "finished", late, late));
      listener.receive(event(UUID.randomUUID(), "started", late, late));
      assertEquals("FINISHED", status(admin, late));
      assertEquals(0L, version(admin, late));

      listener.receive(event(UUID.randomUUID(), "finished", open, open));
      listener.receive(event(UUID.randomUUID(), "started", open, open));
      assertEquals("FINISHED", status(admin, open));
      assertEquals(1L, version(admin, open));

      String audit = event(UUID.randomUUID(), "audit-recorded", open, open);
      assertFalse(references.apply(CloudEvents.read(audit)));
      assertThrows(
          IllegalArgumentException.class,
          () -> listener.receive(event(UUID.randomUUID(), "started", open, late)));
      assertThrows(
          IllegalArgumentException.class,
          () -> listener.receive(event(UUID.randomUUID(), "started", null, late)));
      assertEquals(
          5,
          admin.queryForObject(
              "select count(*) from order_service.processed_event where consumer = ?",
              Integer.class,
              EncounterReferences.CONSUMER));

      assertEquals(2, visible("ord_runtime", TENANT));
      assertEquals(0, visible("ord_runtime", OTHER_TENANT));
      String insert =
          """
          insert into order_service.encounter_reference
            (id, tenant_id, facility_id, patient_id, status, created_by, updated_by)
          values (gen_random_uuid(), '%1$s', '%2$s', '%2$s', 'OPEN', '%2$s', '%2$s')
          """
              .formatted(TENANT, ACTOR);
      assertRefused("ord_runtime", insert);
      assertRefused("ord_runtime", "update order_service.encounter_reference set status = 'OPEN'");
      assertRefused("ord_reference", "delete from order_service.encounter_reference");
      assertRefused("ord_reference", "select count(*) from order_service.service_order");
    }
  }

  private static String event(UUID id, String kind, UUID encounter, UUID subject) {
    String data = "{\"encounterId\":\"%s\",\"patientId\":\"%s\"}".formatted(encounter, PATIENT);
    if (encounter == null) {
      data = "{}";
    }
    return """
    {"specversion":"1.0","id":"%1$s","source":"/encounter","type":"enc.encounter.%2$s.v1",
     "time":"2026-12-24T03:00:00Z","subject":"%3$s",
     "data":{"eventId":"%1$s","occurredAt":"2026-12-24T03:00:00Z","tenantId":"%4$s",
             "facilityId":"%5$s","actorId":"%6$s","traceId":"0af7651916cd43dd8448eb211c80319c",
             "data":%7$s}}
    """
        .formatted(id, kind, subject, TENANT, FACILITY, ACTOR, data);
  }

  private static String status(JdbcTemplate admin, UUID encounter) {
    return admin.queryForObject(
        "select status from order_service.encounter_reference where id = ?",
        String.class,
        encounter);
  }

  private static long version(JdbcTemplate admin, UUID encounter) {
    return admin.queryForObject(
        "select version from order_service.encounter_reference where id = ?",
        Long.class,
        encounter);
  }

  private static int visible(String role, UUID tenant) throws Exception {
    try (var connection = source(role).getConnection()) {
      var single = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      single.queryForObject(
          "select set_config('app.tenant_id', ?, false)", String.class, tenant.toString());
      return single.queryForObject(
          "select count(*) from order_service.encounter_reference", Integer.class);
    }
  }

  private static void assertRefused(String role, String sql) {
    var failure =
        assertThrows(DataAccessException.class, () -> new JdbcTemplate(source(role)).execute(sql));
    String reason = failure.getMostSpecificCause().getMessage();
    assertTrue(reason.contains("permission denied"), reason);
  }

  private static PGSimpleDataSource source(String role) {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(role);
    source.setPassword("synthetic");
    return source;
  }

  private static JdbcTemplate prepareDatabase() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "order_service");
    var admin = new JdbcTemplate(source);
    // Mirrors config/provision-service-schemas.sql for the application and consumer roles.
    admin.execute("create role ord_runtime login password 'synthetic'");
    admin.execute("create role ord_reference login password 'synthetic'");
    admin.execute("grant usage on schema order_service to ord_runtime, ord_reference");
    admin.execute("grant select on order_service.encounter_reference to ord_runtime");
    admin.execute(
        "grant select, insert, update on order_service.encounter_reference to ord_reference");
    admin.execute("grant select, insert on order_service.processed_event to ord_reference");
    return admin;
  }
}
