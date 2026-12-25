package com.arkaa.patient.adapter.out.persistence;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Issue;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Reason;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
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
  private static TransactionTemplate transactions;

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
    transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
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

  /** The same caller with a new Idempotency-Key. */
  private static Context fresh(Context c) {
    return new Context(c.tenant(), c.facility(), c.actor(), UUID.randomUUID());
  }

  private static Context context(UUID tenant) {
    return new Context(tenant, FACILITY, ACTOR, UUID.randomUUID());
  }

  @Test
  void thePrintablePatientCarriesOnlyMaskedIdentifiers() {
    var id = patient();
    db.update(
        "update patient_service.patient_master set abha_number='91-1234-5678-9012' where id=?", id);
    var printable = store.printable(context(TENANT), id).orElseThrow();
    assertEquals("Synthetic", printable.name());
    assertEquals(30, printable.age());
    assertTrue(printable.ageEstimated());
    assertEquals("OTHER", printable.gender());
    assertEquals("90XXXXXX00", printable.maskedMobile());
    assertEquals("XX-XXXX-XXXX-9012", printable.abhaNumber());
  }

  @Test
  void aPatientIsPrintableOnlyInItsOwnTenantFacilityAndClassification() {
    assertTrue(store.printable(context(UUID.randomUUID()), patient()).isEmpty());
    assertTrue(
        store
            .printable(new Context(TENANT, UUID.randomUUID(), ACTOR, UUID.randomUUID()), patient())
            .isEmpty());
    assertTrue(store.printable(context(TENANT), patient("RESTRICTED")).isEmpty());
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
    transactions.executeWithoutResult(status -> {
      store.lock(c, id, "PATIENT_CARD");
      assertEquals(1, advisoryLocks());
    });
    assertEquals(0, advisoryLocks());
  }

  @Test
  void concurrentIssuesForThePatientAreNumberedOneAfterTheOther() throws Exception {
    var id = patient();
    var c = context(TENANT);
    var start = new CountDownLatch(1);
    Callable<Integer> issue =
        () -> {
          start.await();
          return transactions.execute(status -> {
            store.lock(c, id, "PATIENT_CARD");
            var last = store.lastReprint(c, id, "PATIENT_CARD");
            var next = last.isEmpty() ? new Issue(0, null, null) : new Issue(1, Reason.LOST, null);
            store.record(fresh(c), id, "PATIENT_CARD", UUID.randomUUID(), next);
            return next.reprintNo();
          });
        };
    var pool = Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(issue);
      var second = pool.submit(issue);
      start.countDown();
      assertEquals(Set.of(0, 1), Set.of(first.get(30, SECONDS), second.get(30, SECONDS)));
    } finally {
      pool.shutdownNow();
    }
    assertEquals(OptionalInt.of(1), store.lastReprint(c, id, "PATIENT_CARD"));
  }

  private static int advisoryLocks() {
    return db.queryForObject(
        "select count(*) from pg_locks where locktype = 'advisory'", Integer.class);
  }

  @Test
  void printedDocumentsAreListedNewestFirstForTheTenantOnly() {
    var id = patient();
    var c = context(TENANT);
    store.record(fresh(c), id, "PATIENT_CARD", UUID.randomUUID(), new Issue(0, null, null));
    store.record(fresh(c), id, "PATIENT_REG_SLIP", UUID.randomUUID(), new Issue(0, null, null));
    store.record(
        fresh(c), id, "PATIENT_CARD", UUID.randomUUID(), new Issue(1, Reason.DAMAGED, null));
    var all = store.printed(c, id, null, 10);
    assertEquals(
        List.of("PATIENT_CARD#1", "PATIENT_REG_SLIP#0", "PATIENT_CARD#0"),
        all.stream().map(p -> p.documentType() + "#" + p.reprintNo()).toList());
    assertEquals("DAMAGED", all.getFirst().reasonCode());
    assertEquals(ACTOR, all.getFirst().issuedBy());
    assertEquals(2, store.printed(c, id, all.getFirst().id(), 10).size());
    assertEquals(1, store.printed(c, id, null, 1).size());
    assertTrue(store.printed(context(UUID.randomUUID()), id, null, 10).isEmpty());
    store.auditRead(c, id);
    assertEquals(
        1,
        db.queryForObject(
            "select count(*) from patient_service.patient_access where operation = ?"
                + " and patient_ids = ?::uuid[]",
            Integer.class,
            "READ_PRINTED_DOCUMENTS",
            "{" + id + "}"));
  }

  @Test
  void anIssueIsFoundAgainOnlyByItsActorAndIdempotencyKey() {
    var id = patient();
    var c = context(TENANT);
    var document = UUID.randomUUID();
    assertTrue(store.issuedWith(c).isEmpty());
    store.record(c, id, "PATIENT_CARD", document, new Issue(0, null, null));
    assertEquals(document, store.issuedWith(c).orElseThrow().documentId());
    var other = new Context(TENANT, FACILITY, UUID.randomUUID(), c.key());
    assertTrue(store.issuedWith(other).isEmpty());
    assertTrue(store.issuedWith(context(TENANT)).isEmpty());
    assertThrows(
        DataIntegrityViolationException.class,
        () -> store.record(c, id, "PATIENT_REG_SLIP", UUID.randomUUID(), new Issue(0, null, null)));
  }

  @Test
  void reprintsAreNumberedAndAudited() {
    var id = patient();
    var c = context(TENANT);
    assertEquals(OptionalInt.empty(), store.lastReprint(c, id, "PATIENT_CARD"));
    store.record(fresh(c), id, "PATIENT_CARD", UUID.randomUUID(), new Issue(0, null, null));
    store.record(fresh(c), id, "PATIENT_CARD", UUID.randomUUID(), new Issue(1, Reason.LOST, null));
    store.audit(c, id, "PATIENT_CARD", new Issue(1, Reason.LOST, null));
    assertEquals(
        1,
        db.queryForObject(
            "select count(*) from patient_service.audit_pending where entity_id=? and action='PRINT' and reason='LOST'",
            Integer.class,
            id));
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
    store.record(fresh(c), id, "PATIENT_CARD", UUID.randomUUID(), new Issue(0, null, null));
    assertThrows(
        DataIntegrityViolationException.class,
        () ->
            store.record(
                fresh(c), id, "PATIENT_CARD", UUID.randomUUID(), new Issue(1, null, null)));
    assertThrows(
        DataIntegrityViolationException.class,
        () ->
            store.record(
                fresh(c), id, "PATIENT_CARD", UUID.randomUUID(), new Issue(0, null, null)));
  }
}
