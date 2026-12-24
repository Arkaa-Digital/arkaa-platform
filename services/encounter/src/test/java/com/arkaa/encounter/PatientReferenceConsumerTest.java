package com.arkaa.encounter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.encounter.adapter.in.events.PatientEventListener;
import com.arkaa.encounter.adapter.out.persistence.PatientReferenceStore;
import com.arkaa.encounter.application.PatientReferences;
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
class PatientReferenceConsumerTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  @Test
  void patientEvents_keepTheReferenceTableOnceAndInAnyOrder() throws Exception {
    var admin = prepareDatabase();
    String url = DATABASE.getJdbcUrl();
    try (var store = new PatientReferenceStore(url, "enc_reference", "synthetic")) {
      var references = new PatientReferences(store);
      var listener = new PatientEventListener(references);
      UUID registered = UUID.randomUUID();
      UUID deceased = UUID.randomUUID();

      String registration = event(UUID.randomUUID(), "registered", registered, registered);
      listener.receive(registration);
      assertEquals("ACTIVE", status(admin, registered));
      assertEquals(
          FACILITY,
          admin.queryForObject(
              "select facility_id from encounter_service.patient_reference where id = ?",
              UUID.class,
              registered));
      assertFalse(references.apply(CloudEvents.read(registration)));
      assertEquals(0L, version(admin, registered));

      listener.receive(event(UUID.randomUUID(), "deceased", deceased, deceased));
      listener.receive(event(UUID.randomUUID(), "registered", deceased, deceased));
      assertEquals("DECEASED", status(admin, deceased));
      assertEquals(0L, version(admin, deceased));

      listener.receive(event(UUID.randomUUID(), "deactivated", registered, registered));
      assertEquals("INACTIVE", status(admin, registered));
      listener.receive(event(UUID.randomUUID(), "merged", registered, registered));
      listener.receive(event(UUID.randomUUID(), "deactivated", registered, registered));
      assertEquals("MERGED", status(admin, registered));
      assertEquals(2L, version(admin, registered));

      String updated = event(UUID.randomUUID(), "updated", deceased, deceased);
      assertFalse(references.apply(CloudEvents.read(updated)));
      assertThrows(
          IllegalArgumentException.class,
          () -> listener.receive(event(UUID.randomUUID(), "registered", registered, deceased)));
      assertThrows(
          IllegalArgumentException.class,
          () -> listener.receive(event(UUID.randomUUID(), "registered", null, deceased)));
      assertEquals(
          6,
          admin.queryForObject(
              "select count(*) from encounter_service.processed_event where consumer = ?",
              Integer.class,
              PatientReferences.CONSUMER));

      assertEquals(2, visible("enc_runtime", TENANT));
      assertEquals(0, visible("enc_runtime", OTHER_TENANT));
      String insert =
          """
          insert into encounter_service.patient_reference
            (id, tenant_id, status, created_by, updated_by)
          values (gen_random_uuid(), '%1$s', 'ACTIVE', '%2$s', '%2$s')
          """
              .formatted(TENANT, ACTOR);
      assertRefused("enc_runtime", insert);
      assertRefused(
          "enc_runtime", "update encounter_service.patient_reference set status = 'ACTIVE'");
      assertRefused("enc_reference", "delete from encounter_service.patient_reference");
      assertRefused("enc_reference", "select count(*) from encounter_service.encounter");
    }
  }

  private static String event(UUID id, String kind, UUID patient, UUID subject) {
    String data = patient == null ? "{}" : "{\"patientId\":\"" + patient + "\"}";
    return """
    {"specversion":"1.0","id":"%1$s","source":"/patient","type":"pat.patient.%2$s.v1",
     "time":"2026-12-24T03:00:00Z","subject":"%3$s",
     "data":{"eventId":"%1$s","occurredAt":"2026-12-24T03:00:00Z","tenantId":"%4$s",
             "facilityId":"%5$s","actorId":"%6$s","traceId":"0af7651916cd43dd8448eb211c80319c",
             "data":%7$s}}
    """
        .formatted(id, kind, subject, TENANT, FACILITY, ACTOR, data);
  }

  private static String status(JdbcTemplate admin, UUID patient) {
    return admin.queryForObject(
        "select status from encounter_service.patient_reference where id = ?",
        String.class,
        patient);
  }

  private static long version(JdbcTemplate admin, UUID patient) {
    return admin.queryForObject(
        "select version from encounter_service.patient_reference where id = ?",
        Long.class,
        patient);
  }

  private static int visible(String role, UUID tenant) throws Exception {
    try (var connection = source(role).getConnection()) {
      var single = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      single.queryForObject(
          "select set_config('app.tenant_id', ?, false)", String.class, tenant.toString());
      return single.queryForObject(
          "select count(*) from encounter_service.patient_reference", Integer.class);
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
    ServiceMigrations.migrate(source, "encounter_service");
    var admin = new JdbcTemplate(source);
    // Mirrors config/provision-service-schemas.sql for the application and consumer roles.
    admin.execute("create role enc_runtime login password 'synthetic'");
    admin.execute("create role enc_reference login password 'synthetic'");
    admin.execute("grant usage on schema encounter_service to enc_runtime, enc_reference");
    admin.execute("grant select on encounter_service.patient_reference to enc_runtime");
    admin.execute(
        "grant select, insert, update on encounter_service.patient_reference to enc_reference");
    admin.execute("grant select, insert on encounter_service.processed_event to enc_reference");
    return admin;
  }
}
