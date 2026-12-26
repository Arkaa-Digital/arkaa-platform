package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

class PatientOperationsTest implements Directory {
  private final UUID actor = UUID.randomUUID(), key = UUID.randomUUID();
  private final List<String> checks = new java.util.ArrayList<>();
  private boolean permitted = true;
  private final PatientOperations service =
      new PatientOperations(
          this,
          Clock.systemUTC(),
          actor,
          (tenant, facility, export, user, type) -> {
            checks.add(tenant + "/" + facility + "/" + export + "/" + user + "/" + type);
            return permitted;
          });
  private final Filter filter =
      new Filter("ALL", null, null, null, null, null, null, null, 1, null);
  private final Row row =
      new Row(
          actor,
          "OPD00000001",
          "98XXXXXX10",
          "Example",
          30,
          "OTHER",
          null,
          "ACTIVE",
          Instant.EPOCH,
          false);
  private String audit;
  private boolean failed;
  private int searches;

  private RequestDataScope user(Map<String, Scope> grants) {
    return new RequestDataScope(
        new TenantContext(UUID.randomUUID()),
        new FacilityContext(UUID.randomUUID()),
        actor,
        null,
        grants);
  }

  public List<Row> search(Context c, Filter f) {
    searches++;
    return List.of(row, row);
  }

  public List<Candidate> candidates(Context c, Duplicate d) {
    return d.name().equals("Example") ? List.of(new Candidate(row, true, true, true)) : List.of();
  }

  public void audit(Context c, String operation, List<UUID> patients) {
    if (failed) throw new IllegalStateException();
    audit = operation;
  }

  public void auditExport(Context c, UUID exportId, List<UUID> patients) {
    if (failed) throw new IllegalStateException();
    audit = "EXPORT " + exportId + " " + patients;
  }

  public boolean allocated(Context c, ImportRow row) {
    return true;
  }

  public void ingest(Context c, ImportRow input) {
    audit = "IMPORT";
  }

  @Test
  void exportRequiresBothGrantsAndDurableAudit() {
    var read = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    assertThrows(AccessDeniedException.class, () -> service.page(read, key, filter, true));
    var page = service.page(read, key, filter, false);
    assertEquals(actor, Cursor.parse(page.nextCursor()).id());
    assertEquals("LIST", audit);
    var both = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY, "PAT.PATIENT.EXPORT", Scope.TENANT));
    assertEquals(1, service.page(both, key, filter, true).items().size());
    assertEquals("EXPORT", audit);
    failed = true;
    assertThrows(IllegalStateException.class, () -> service.page(both, key, filter, true));
  }

  @Test
  void checksDuplicateScopeAndPipeline() {
    var input = new Duplicate(null, "Example", null);
    var restricted = user(Map.of("PAT.PATIENT.READ", Scope.OWN));
    assertThrows(AccessDeniedException.class, () -> service.duplicates(restricted, key, input));
    var read = user(Map.of("PAT.PATIENT.READ", Scope.TENANT));
    assertEquals(85, service.duplicates(read, key, input).getFirst().match().score());
    var rowInput =
        new ImportRow(
            "FIXTURE", "Sample", "OTHER", "6000000000", LocalDate.of(2000, 1, 1), null, null, null);
    assertThrows(AccessDeniedException.class, () -> service.ingest(read, key, rowInput));
    service.ingest(user(Map.of("PAT.PATIENT.IMPORT", Scope.FACILITY)), key, rowInput);
    assertEquals("IMPORT", audit);
  }

  @Test
  void exportIdIsCheckedBeforeServingAndRecordsTheIdsReturned() {
    var read = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    var export = UUID.randomUUID();
    var page = service.page(read, key, filter, false, export);
    assertEquals(1, page.items().size());
    assertEquals(
        List.of(
            read.tenant().tenantId()
                + "/"
                + read.facility().facilityId()
                + "/"
                + export
                + "/"
                + actor
                + "/PATIENT"),
        checks);
    assertEquals("EXPORT " + export + " [" + actor + "]", audit);
  }

  @Test
  void refusedExportIdServesAndRecordsNothing() {
    permitted = false;
    var read = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    assertThrows(
        AccessDeniedException.class,
        () -> service.page(read, key, filter, false, UUID.randomUUID()));
    assertEquals(0, searches);
    assertEquals(null, audit);
  }

  @Test
  void withoutAnExportIdTheListBehavesAsBefore() {
    permitted = false;
    var read = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    assertEquals(1, service.page(read, key, filter, false, null).items().size());
    assertEquals("LIST", audit);
    assertEquals(List.of(), checks);
  }

  @Test
  void withoutAnExportCheckEveryExportIdIsRefused() {
    var closed = new PatientOperations(this, Clock.systemUTC(), actor);
    var read = user(Map.of("PAT.PATIENT.READ", Scope.FACILITY));
    assertThrows(
        AccessDeniedException.class,
        () -> closed.page(read, key, filter, false, UUID.randomUUID()));
    assertEquals(0, searches);
  }
}
