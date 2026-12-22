package com.arkaa.workflow.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.arkaa.workflow.application.PipelineRunStore.Claim;
import com.arkaa.workflow.application.PipelineRunStore.Run;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import com.arkaa.workflow.application.PipelineRunStore.Status;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PipelineExecutionTest {
  private static final Scope SCOPE =
      new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private static final UUID RUN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
  private static final String DEFINITION =
      """
      {"schemaVersion":1,"code":"example","steps":[
        {"kind":"source","connector":"input"},
        {"kind":"filter","expression":"row.count > 1"},
        {"kind":"map","expression":"{'total': row.count * 2}"},
        {"kind":"lookup","connector":"catalogue","expression":"{'total':row.total,'label':reference[0].label}"},
        {"kind":"aggregate","expression":"[{'total': rows[0].total, 'label': rows[0].label}]"},
        {"kind":"validate","expression":"row.total > 0"},
        {"kind":"write","connector":"sink"},
        {"kind":"dump-file","connector":"tenant-file"}
      ]}
      """;

  @Test
  void resume_runsTheLibraryAndKeepsExportsInTheRunTenant() {
    var store = new FixtureStore();
    var connectors = new FixtureConnectors();
    var exportCalls = new ArrayList<PipelineConnectors.Operation>();
    engine(
            store,
            connectors,
            (operation, rows) -> {
              exportCalls.add(operation);
              assertEquals(List.of(Map.of("total", 6L, "label", "Example")), rows);
              return RUN;
            })
        .resume(SCOPE, RUN);

    assertEquals(Status.COMPLETED, store.status);
    assertEquals(8, store.step);
    assertEquals(List.of(Map.of("total", 6L, "label", "Example")), connectors.written);
    assertEquals(
        List.of(new PipelineConnectors.Operation(SCOPE, RUN, 7, "tenant-file")), exportCalls);
    assertEquals(List.of("input", "catalogue", "sink"), connectors.names);
  }

  @Test
  void resume_reusesTheFailedStepKeyAndDoesNotRepeatCompletedSteps() {
    var store = new FixtureStore();
    var connectors = new FixtureConnectors();
    connectors.failWrite = true;
    var noExport = new ArrayList<PipelineConnectors.Operation>();
    engine(
            store,
            connectors,
            (operation, rows) -> {
              noExport.add(operation);
              return RUN;
            })
        .resume(SCOPE, RUN);

    assertEquals(Status.FAILED, store.status);
    assertEquals(6, store.step);
    assertEquals("step-failed", store.failure);
    assertEquals(List.of(), noExport);

    connectors.failWrite = false;
    engine(store, connectors, (operation, rows) -> RUN).resume(SCOPE, RUN);
    assertEquals(Status.COMPLETED, store.status);
    assertEquals(List.of("input", "catalogue", "sink", "sink"), connectors.names);
    assertEquals(connectors.writeKeys.getFirst(), connectors.writeKeys.getLast());
  }

  @Test
  void resume_rechecksPermissionBeforeInvokingAnOperation() {
    var store = new FixtureStore();
    var connectors = new FixtureConnectors();
    var checks = new ArrayList<String>();
    var engine =
        new PipelineExecution(
            store,
            new PipelineDefinition((tenant, name, kind) -> {
              checks.add(name);
              return !name.equals("input") || checks.stream().filter("input"::equals).count() == 1;
            }),
            connectors,
            (operation, rows) -> RUN,
            scope -> true,
            Clock.fixed(NOW, ZoneOffset.UTC),
            Duration.ofMinutes(5));
    engine.resume(SCOPE, RUN);
    assertEquals(Status.FAILED, store.status);
    assertEquals(0, store.step);
    assertFalse(connectors.names.contains("input"));
  }

  @Test
  void resume_foreignTenantCannotAcquireTheRun() {
    var other = new Scope(UUID.randomUUID(), SCOPE.facilityId(), SCOPE.actorId());
    var store = new FixtureStore();
    var connectors = new FixtureConnectors();
    engine(store, connectors, (operation, rows) -> RUN).resume(other, RUN);
    assertEquals(Status.PENDING, store.status);
    assertEquals(List.of(), connectors.names);
  }

  @Test
  void resume_revokedActorCannotClaimOrInvokeConnectors() {
    var store = new FixtureStore();
    var connectors = new FixtureConnectors();
    var engine =
        new PipelineExecution(
            store,
            new PipelineDefinition((tenant, name, kind) -> true),
            connectors,
            (operation, rows) -> RUN,
            scope -> false,
            Clock.fixed(NOW, ZoneOffset.UTC),
            Duration.ofMinutes(5));

    engine.resume(SCOPE, RUN);

    assertEquals(Status.PENDING, store.status);
    assertEquals(List.of(), connectors.names);
  }

  @Test
  void resume_accessRevokedDuringExecutionDoesNotWriteOrExport() {
    var store = new FixtureStore();
    var connectors = new FixtureConnectors();
    var checked = new ArrayList<Scope>();
    var engine =
        new PipelineExecution(
            store,
            new PipelineDefinition((tenant, name, kind) -> true),
            connectors,
            (operation, rows) -> RUN,
            scope -> {
              checked.add(scope);
              return store.step < 6;
            },
            Clock.fixed(NOW, ZoneOffset.UTC),
            Duration.ofMinutes(5));

    engine.resume(SCOPE, RUN);

    assertEquals(Status.PENDING, store.status);
    assertEquals(6, store.step);
    assertEquals(List.of("input", "catalogue"), connectors.names);
    assertFalse(checked.isEmpty());
    assertEquals(List.of(SCOPE), checked.stream().distinct().toList());
  }

  @Test
  void resume_accessRevokedAfterClaimFailsBeforeTheConnectorCall() {
    var store = new FixtureStore();
    var connectors = new FixtureConnectors();
    var engine =
        new PipelineExecution(
            store,
            new PipelineDefinition((tenant, name, kind) -> true),
            connectors,
            (operation, rows) -> RUN,
            scope -> store.status == Status.PENDING,
            Clock.fixed(NOW, ZoneOffset.UTC),
            Duration.ofMinutes(5));

    engine.resume(SCOPE, RUN);

    assertEquals(Status.FAILED, store.status);
    assertEquals("step-failed", store.failure);
    assertEquals(List.of(), connectors.names);
  }

  @Test
  void start_withoutExecutionAccessDoesNotInsertARun() {
    var store = new FixtureStore();
    var engine =
        new PipelineExecution(
            store,
            new PipelineDefinition((tenant, name, kind) -> true),
            new FixtureConnectors(),
            (operation, rows) -> RUN,
            scope -> false,
            Clock.fixed(NOW, ZoneOffset.UTC),
            Duration.ofMinutes(5));

    assertEquals(Optional.empty(), engine.start(SCOPE, "example", 1, UUID.randomUUID()));
    assertEquals(0, store.starts);
  }

  @Test
  void start_withExecutionAccessQueuesTheRequestedPublishedVersion() {
    var store = new FixtureStore();
    var engine = engine(store, new FixtureConnectors(), (operation, rows) -> RUN);
    var request = UUID.randomUUID();

    assertEquals(
        Optional.of(new Run(RUN, "example", 1, Status.PENDING)),
        engine.start(SCOPE, "example", 1, request));
    assertEquals(1, store.starts);
    assertEquals(request, store.request);
    assertEquals(0, store.step);
  }

  private static PipelineExecution engine(
      FixtureStore store, FixtureConnectors connectors, TenantFileExport exports) {
    return new PipelineExecution(
        store,
        new PipelineDefinition((tenant, name, kind) -> tenant.equals(SCOPE.tenantId())),
        connectors,
        exports,
        scope -> true,
        Clock.fixed(NOW, ZoneOffset.UTC),
        Duration.ofMinutes(5));
  }

  private static final class FixtureStore implements PipelineRunStore {
    private int step;
    private int starts;
    private UUID request;
    private Status status = Status.PENDING;
    private List<Map<String, Object>> rows = List.of();
    private String failure;

    @Override
    public Optional<Run> start(Scope scope, String code, int version, UUID request) {
      assertEquals(SCOPE, scope);
      starts++;
      this.request = request;
      return Optional.of(new Run(RUN, code, version, Status.PENDING));
    }

    @Override
    public Optional<Claim> claim(Scope scope, UUID runId, Instant now, Instant expires) {
      if (!SCOPE.equals(scope) || !RUN.equals(runId) || status == Status.COMPLETED) {
        return Optional.empty();
      }
      status = Status.RUNNING;
      return Optional.of(new Claim(SCOPE, RUN, UUID.randomUUID(), step, DEFINITION, rows));
    }

    @Override
    public boolean save(Claim claim, List<Map<String, Object>> output, UUID fileId, boolean last) {
      assertEquals(step++, claim.step());
      rows = output;
      status = last ? Status.COMPLETED : Status.PENDING;
      return true;
    }

    @Override
    public void fail(Claim claim, String code) {
      assertEquals(step, claim.step());
      status = Status.FAILED;
      failure = code;
    }
  }

  private static final class FixtureConnectors implements PipelineConnectors {
    private final List<String> names = new ArrayList<>();
    private final List<String> writeKeys = new ArrayList<>();
    private List<Map<String, Object>> written;
    private boolean failWrite;

    @Override
    public List<Map<String, Object>> source(Operation operation) {
      names.add(operation.connector());
      return List.of(Map.of("count", 1), Map.of("count", 3));
    }

    @Override
    public List<Map<String, Object>> lookup(Operation operation, List<Map<String, Object>> rows) {
      names.add(operation.connector());
      return List.of(Map.of("label", "Example"));
    }

    @Override
    public void write(Operation operation, List<Map<String, Object>> rows) {
      names.add(operation.connector());
      writeKeys.add(operation.requestKey());
      if (failWrite) {
        throw new IllegalStateException("Fixture write failed");
      }
      written = rows;
    }
  }
}
