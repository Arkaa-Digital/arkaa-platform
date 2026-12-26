package com.arkaa.organisation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.organisation.application.Organisation.Facility;
import com.arkaa.organisation.application.Organisation.FacilityInput;
import com.arkaa.platform.persistence.PersistenceContext;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/** CORE-049: facility list pages served for an export are checked first and audited by id. */
class FacilityExportTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final UUID EXPORT = UUID.randomUUID();

  private final List<Object[]> audited = new ArrayList<>();
  private final List<String> searched = new ArrayList<>();

  private static Facility facility(int i) {
    return new Facility(
        UUID.randomUUID(),
        new FacilityInput("F" + i, "Facility " + i, "CLINIC", Map.of(), "29", "Asia/Kolkata", null),
        "ACTIVE",
        null,
        0);
  }

  private Organisation records(int rows) {
    return (Organisation)
        Proxy.newProxyInstance(
            Organisation.class.getClassLoader(),
            new Class<?>[] {Organisation.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "search" -> {
                    searched.add((String) args[0]);
                    yield IntStream.range(0, rows).mapToObj(FacilityExportTest::facility).toList();
                  }
                  case "auditExport" -> {
                    audited.add(args);
                    yield null;
                  }
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }

  private OrganisationAdministration administration(
      int rows, OrganisationAdministration.ExportGate gate) {
    return new OrganisationAdministration(records(rows), event -> {}, Clock.systemUTC(), gate);
  }

  @Test
  void confirmedExportServesThePageAndRecordsOnlyTheIdsReturned() {
    var asked = new ArrayList<Object[]>();
    var administration =
        administration(
            201,
            (tenant, facility, exportId, user, type) -> {
              asked.add(new Object[] {tenant, facility, exportId, user, type});
              return true;
            });
    PersistenceContext.run(
        new TenantContext(TENANT),
        ACTOR,
        () -> {
          var rows = administration.search("", "", EXPORT, FACILITY);
          assertEquals(201, rows.size());
          assertEquals(1, audited.size());
          assertEquals(EXPORT, audited.getFirst()[0]);
          assertEquals(FACILITY, audited.getFirst()[1]);
          assertEquals("FACILITY", audited.getFirst()[2]);
          @SuppressWarnings("unchecked")
          var ids = (List<UUID>) audited.getFirst()[3];
          assertEquals(rows.stream().limit(200).map(Facility::id).toList(), ids);
        });
    assertEquals(List.of(TENANT, FACILITY, EXPORT, ACTOR, "FACILITY"), List.of(asked.getFirst()));
  }

  @Test
  void theExportCheckRunsBeforeTheTransactionOpens() {
    var open = new boolean[1];
    var openWhenChecked = new ArrayList<Boolean>();
    TransactionOperations transactions =
        new TransactionOperations() {
          @Override
          public <T> T execute(TransactionCallback<T> action) {
            open[0] = true;
            try {
              return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
              open[0] = false;
            }
          }
        };
    var administration =
        new OrganisationAdministration(
            records(3),
            event -> {},
            Clock.systemUTC(),
            (tenant, facility, exportId, user, type) -> {
              openWhenChecked.add(open[0]);
              return true;
            },
            transactions);
    PersistenceContext.run(
        new TenantContext(TENANT),
        ACTOR,
        () -> assertEquals(3, administration.search("", "", EXPORT, FACILITY).size()));
    assertEquals(List.of(false), openWhenChecked);
    assertEquals(1, searched.size());
    assertEquals(1, audited.size());
  }

  @Test
  void refusedExportReturnsNothingAndReadsNothing() {
    var administration = administration(3, (tenant, facility, exportId, user, type) -> false);
    PersistenceContext.run(
        new TenantContext(TENANT),
        ACTOR,
        () ->
            assertThrows(
                AccessDeniedException.class,
                () -> administration.search("", "", EXPORT, FACILITY)));
    assertTrue(searched.isEmpty());
    assertTrue(audited.isEmpty());
  }

  @Test
  void withoutAnExportCheckEveryExportIdIsRefused() {
    var administration = new OrganisationAdministration(records(3), event -> {}, Clock.systemUTC());
    PersistenceContext.run(
        new TenantContext(TENANT),
        ACTOR,
        () ->
            assertThrows(
                AccessDeniedException.class,
                () -> administration.search("", "", EXPORT, FACILITY)));
    assertTrue(searched.isEmpty());
  }

  @Test
  void withoutAnExportIdTheListBehavesAsBefore() {
    var administration = administration(3, (tenant, facility, exportId, user, type) -> false);
    PersistenceContext.run(
        new TenantContext(TENANT),
        ACTOR,
        () -> assertEquals(3, administration.search("", "", null, FACILITY).size()));
    assertTrue(audited.isEmpty());
  }

  private static final class RecordingManager extends AbstractPlatformTransactionManager {
    final List<Boolean> readOnly = new ArrayList<>();

    @Override
    protected Object doGetTransaction() {
      return new Object();
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
      readOnly.add(definition.isReadOnly());
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {}

    @Override
    protected void doRollback(DefaultTransactionStatus status) {}
  }

  @Test
  void thePlainListRunsReadOnlyAndTheExportPageReadWrite() {
    var manager = new RecordingManager();
    var administration =
        new OrganisationAdministration(
            records(3),
            event -> {},
            Clock.systemUTC(),
            (tenant, facility, exportId, user, type) -> true,
            new TransactionTemplate(manager));
    PersistenceContext.run(
        new TenantContext(TENANT),
        ACTOR,
        () -> {
          assertEquals(3, administration.search("", "", null, FACILITY).size());
          assertEquals(3, administration.search("", "", EXPORT, FACILITY).size());
        });
    assertEquals(List.of(true, false), manager.readOnly);
    assertEquals(1, audited.size());
  }

  @Test
  void withoutATransactionTemplateTheSameOperationsAreUsed() {
    var none = TransactionOperations.withoutTransaction();
    assertSame(none, OrganisationAdministration.readOnly(none));
  }
}
