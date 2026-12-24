package com.arkaa.patient.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Issue;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Reason;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class PrintedDocumentStoreTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static JdbcTemplate db;
  private static PrintedDocumentStore store;

  @BeforeAll
  static void migrate() {
    var source =
        new DriverManagerDataSource(
            DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    new JdbcTemplate(source).execute("create role patient_service_app nologin");
    new JdbcTemplate(source).execute("create role patient_service_owner superuser nologin");
    ServiceMigrations.migrate(source, "patient_service");
    db = new JdbcTemplate(source);
    store = new PrintedDocumentStore(JdbcClient.create(source));
  }

  private static UUID patient() {
    return patient("STANDARD");
  }

  private static UUID patient(String classification) {
    var id = UUID.randomUUID();
    db.update(
        """
        insert into patient_service.patient_master(id,tenant_id,facility_id,registered_facility_id,
          uhid,first_name,gender,primary_mobile,age_years,registration_source,status,
          created_by,updated_by)
        values (?,?,?,?,?,'Synthetic','OTHER','9000000000',30,'COUNTER','ACTIVE',?,?)
        """,
        id,
        TENANT,
        FACILITY,
        FACILITY,
        "U" + id.toString().substring(0, 8),
        ACTOR,
        ACTOR);
    // Classification is an administrative step of the schema owner, never of registration.
    db.execute(
        "set role patient_service_owner; update patient_service.patient_master"
            + " set disclosure_classification = '"
            + classification
            + "' where id = '"
            + id
            + "'; reset role");
    return id;
  }

  private static Context context(UUID tenant) {
    return new Context(tenant, FACILITY, ACTOR, UUID.randomUUID());
  }

  @Test
  void aPatientIsVisibleOnlyInItsOwnTenantAndFacility() {
    var id = patient();
    assertTrue(store.visible(context(TENANT), id));
    assertFalse(store.visible(context(UUID.randomUUID()), id));
    assertFalse(
        store.visible(new Context(TENANT, UUID.randomUUID(), ACTOR, UUID.randomUUID()), id));
  }

  @Test
  void aPatientWithoutStandardDisclosureIsNeverVisible() {
    assertFalse(store.visible(context(TENANT), patient("UNKNOWN")));
  }

  @Test
  void onlyAnActivePatientIsActive() {
    var id = patient();
    assertTrue(store.active(context(TENANT), id));
    assertFalse(store.active(context(UUID.randomUUID()), id));
    db.update("update patient_service.patient_master set status = 'INACTIVE' where id = ?", id);
    assertTrue(store.visible(context(TENANT), id));
    assertFalse(store.active(context(TENANT), id));
  }

  @Test
  void theIssueLockIsHeldUntilTheTransactionEnds() {
    var id = patient();
    var c = context(TENANT);
    store.lock(c, id, "PATIENT_CARD");
    assertEquals(
        0,
        db.queryForObject(
            "select count(*) from pg_locks where locktype = 'advisory'", Integer.class));
  }

  @Test
  void reprintsAreNumberedAndAudited() {
    var id = patient();
    var c = context(TENANT);
    assertEquals(OptionalInt.empty(), store.lastReprint(c, id, "PATIENT_CARD"));
    store.record(c, id, "PATIENT_CARD", UUID.randomUUID(), new Issue(0, null, null));
    store.record(c, id, "PATIENT_CARD", UUID.randomUUID(), new Issue(1, Reason.LOST, null));
    store.audit(c, id, "PATIENT_CARD", new Issue(1, Reason.LOST, null));
    assertEquals(OptionalInt.of(1), store.lastReprint(c, id, "PATIENT_CARD"));
    assertEquals(OptionalInt.empty(), store.lastReprint(c, id, "PATIENT_REG_SLIP"));
    assertEquals(
        1,
        db.queryForObject(
            "select count(*) from patient_service.patient_access where operation = ?",
            Integer.class,
            "REPRINT_PATIENT_CARD"));
  }

  @Test
  void anIssuedDocumentIsNeverChangedOrRemoved() {
    var id = patient();
    store.record(context(TENANT), id, "PATIENT_CARD", UUID.randomUUID(), new Issue(0, null, null));
    assertThrows(
        DataAccessException.class,
        () ->
            db.update(
                "update patient_service.patient_printed_document set reprint_no = 5"
                    + " where patient_id = ?",
                id));
    assertThrows(
        DataAccessException.class,
        () ->
            db.update(
                "delete from patient_service.patient_printed_document where patient_id = ?", id));
    assertEquals(
        1,
        db.queryForObject(
            "select count(*) from patient_service.patient_printed_document where patient_id = ?",
            Integer.class,
            id));
  }

  @Test
  void theDatabaseRefusesAReprintWithoutReasonOrTwice() {
    var id = patient();
    var c = context(TENANT);
    store.record(c, id, "PATIENT_CARD", UUID.randomUUID(), new Issue(0, null, null));
    assertThrows(
        DataIntegrityViolationException.class,
        () -> store.record(c, id, "PATIENT_CARD", UUID.randomUUID(), new Issue(1, null, null)));
    assertThrows(
        DataIntegrityViolationException.class,
        () -> store.record(c, id, "PATIENT_CARD", UUID.randomUUID(), new Issue(0, null, null)));
  }
}
