package com.arkaa.patient.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.adapter.out.privacy.IdentifierProtector;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.Registration;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class RegistrationStoreTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID BARE_FACILITY = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final LocalDate BORN = LocalDate.of(1990, 5, 1);
  private static final String SERIES =
      """
      insert into patient_service.patient_uhid_series
        (id, tenant_id, facility_id, prefix, created_by, updated_by)
      values (gen_random_uuid(), ?, ?, 'OPD', ?, ?)
      """;

  @Test
  void allocatesUhidsRegistersFindsSuspectsAndAnswersRepeatedRequests() throws Exception {
    var admin = prepareDatabase();
    try (var connection = runtime()) {
      var single = new SingleConnectionDataSource(connection, true);
      var store = new RegistrationStore(JdbcClient.create(single));
      var directory =
          new PatientStore(
              JdbcClient.create(single), new IdentifierProtector("test", key(1), key(2)));
      var first = new Context(TENANT, FACILITY, ACTOR, UUID.randomUUID());

      assertEquals(Optional.of("OPD00000001"), store.nextUhid(first));
      assertEquals(Optional.of("OPD00000002"), store.nextUhid(first));
      assertEquals(
          Optional.empty(), store.nextUhid(new Context(TENANT, BARE_FACILITY, ACTOR, first.key())));

      var asha = new Registration("Asha", "Rao", "FEMALE", "9876543210", BORN);
      UUID earlier = store.register(first, asha, "OPD00000001");
      assertEquals(Optional.empty(), store.byRequest(first));
      directory.audit(first, "REGISTER", List.of(earlier));
      var repeated = store.byRequest(first).orElseThrow();
      assertEquals(earlier, repeated.id());
      assertEquals("OPD00000001", repeated.uhid());
      assertEquals("9876543210", repeated.mobile());
      assertThrows(
          DuplicateKeyException.class, () -> directory.audit(first, "REGISTER", List.of(earlier)));

      var second = new Context(TENANT, FACILITY, ACTOR, UUID.randomUUID());
      UUID again = store.register(second, asha, "OPD00000002");
      var suspects = store.suspects(second, asha, again);
      assertEquals(1, suspects.size());
      assertEquals(earlier, suspects.getFirst().id());
      assertTrue(suspects.getFirst().mobile() && suspects.getFirst().name());
      assertTrue(suspects.getFirst().birth());
      store.recordSuspect(second, again, earlier, 85);
      var other = new Registration("Ravi", null, "MALE", "9123456789", BORN);
      assertTrue(store.suspects(second, other, again).isEmpty());

      assertEquals(
          "UNKNOWN",
          admin.queryForObject(
              "select disclosure_classification from patient_service.patient_master where id = ?",
              String.class,
              again));
      assertEquals(
          85,
          admin.queryForObject(
              "select score from patient_service.patient_duplicate_candidate where patient_id = ?",
              Integer.class,
              again));
      assertEquals("OPD00000001", store.details(first, earlier).orElseThrow().uhid());
      var colleague = new Context(TENANT, FACILITY, UUID.randomUUID(), first.key());
      assertTrue(store.details(colleague, earlier).isEmpty());
      var elsewhere = new Context(TENANT, BARE_FACILITY, ACTOR, first.key());
      assertTrue(store.details(elsewhere, earlier).isEmpty());
      assertEquals("OPD00000002", store.details(second, again).orElseThrow().uhid());
      admin.update("update patient_service.patient_master set is_vip = true where id = ?", earlier);
      assertTrue(store.details(first, earlier).isEmpty());
      String imported = "update patient_service.patient_master set registration_source = 'IMPORT'";
      admin.update(imported + " where id = ?", again);
      assertTrue(store.details(second, again).isEmpty());

      var runtime = new JdbcTemplate(single);
      refused(runtime, "insert into patient_service.patient_uhid_series (id) values (null)");
      refused(runtime, "update patient_service.patient_uhid_series set prefix = 'IPD'");
      refused(runtime, "delete from patient_service.patient_duplicate_candidate");
      assertThrows(
          DuplicateKeyException.class,
          () -> admin.update(SERIES, TENANT, BARE_FACILITY, ACTOR, ACTOR));
    }
  }

  private static void refused(JdbcTemplate runtime, String sql) {
    var failure = assertThrows(DataAccessException.class, () -> runtime.update(sql));
    String reason = failure.getMostSpecificCause().getMessage();
    assertTrue(reason.contains("permission denied"), reason);
  }

  private static byte[] key(int seed) {
    var key = new byte[32];
    key[0] = (byte) seed;
    return key;
  }

  private static Connection runtime() throws Exception {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser("pat_runtime");
    source.setPassword("synthetic");
    var connection = source.getConnection();
    String tenant = "select set_config('app.tenant_id', ?, false)";
    try (var statement = connection.prepareStatement(tenant)) {
      statement.setString(1, TENANT.toString());
      statement.execute();
    }
    return connection;
  }

  private static JdbcTemplate prepareDatabase() throws Exception {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    var admin = new JdbcTemplate(source);
    String provisioning =
        Files.readString(Path.of("..", "..", "config", "provision-service-schemas.sql"));
    admin.execute(provisioning);
    var owner = new PGSimpleDataSource();
    owner.setURL(DATABASE.getJdbcUrl());
    owner.setUser(DATABASE.getUsername());
    owner.setPassword(DATABASE.getPassword());
    owner.setOptions("-c role=patient_service_owner");
    ServiceMigrations.migrate(owner, "patient_service");
    admin.execute(provisioning);
    admin.execute("create role pat_runtime login password 'synthetic' in role patient_service_app");
    source.setOptions("-c app.tenant_id=" + TENANT);
    admin.update(SERIES, TENANT, FACILITY, ACTOR, ACTOR);
    return admin;
  }
}
