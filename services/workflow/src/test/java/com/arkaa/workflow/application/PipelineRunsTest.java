package com.arkaa.workflow.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.workflow.application.PipelineRunStore.Claim;
import com.arkaa.workflow.application.PipelineRunStore.Run;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import com.arkaa.workflow.application.PipelineRunStore.Status;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PipelineRunsTest {
  private static final Scope OWNER =
      new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private static final Scope OTHER_TENANT =
      new Scope(UUID.randomUUID(), OWNER.facilityId(), OWNER.actorId());

  @Test
  void start_queuesAPublishedVersionForThePermittedCaller() {
    var store = new FixtureStore();
    var runs = new PipelineRuns(store, scope -> true);

    var run = runs.start(OWNER, "example", 1, UUID.randomUUID()).orElseThrow();

    assertEquals(Status.PENDING, run.status());
    assertEquals("example", run.pipelineCode());
    assertEquals(1, store.started.size());
  }

  @Test
  void start_withoutExecutionAccessQueuesNothing() {
    var store = new FixtureStore();
    var runs = new PipelineRuns(store, scope -> false);

    assertTrue(runs.start(OWNER, "example", 1, UUID.randomUUID()).isEmpty());
    assertTrue(store.started.isEmpty());
  }

  @Test
  void start_rejectsAMissingCodeVersionOrKey() {
    var runs = new PipelineRuns(new FixtureStore(), scope -> true);
    var key = UUID.randomUUID();

    assertThrows(IllegalArgumentException.class, () -> runs.start(OWNER, " ", 1, key));
    assertThrows(IllegalArgumentException.class, () -> runs.start(OWNER, "example", 0, key));
    assertThrows(NullPointerException.class, () -> runs.start(OWNER, "example", 1, null));
  }

  @Test
  void find_returnsOnlyRunsOfTheCallersScope() {
    var store = new FixtureStore();
    var runs = new PipelineRuns(store, scope -> true);
    var run = runs.start(OWNER, "example", 1, UUID.randomUUID()).orElseThrow();

    assertEquals(run, runs.find(OWNER, run.id()).orElseThrow());
    assertTrue(runs.find(OTHER_TENANT, run.id()).isEmpty());
  }

  @Test
  void find_withoutExecutionAccessHidesTheRun() {
    var store = new FixtureStore();
    var run = new PipelineRuns(store, scope -> true).start(OWNER, "example", 1, UUID.randomUUID());
    var denied = new PipelineRuns(store, scope -> false);

    assertTrue(denied.find(OWNER, run.orElseThrow().id()).isEmpty());
  }

  private static final class FixtureStore implements PipelineRunStore {
    private final Map<UUID, Scope> owners = new HashMap<>();
    private final List<Run> started = new ArrayList<>();

    @Override
    public Optional<Run> start(Scope scope, String code, int version, UUID request) {
      var run = new Run(UUID.randomUUID(), code, version, Status.PENDING);
      owners.put(run.id(), scope);
      started.add(run);
      return Optional.of(run);
    }

    @Override
    public Optional<Run> find(Scope scope, UUID runId) {
      return started.stream()
          .filter(run -> run.id().equals(runId) && scope.equals(owners.get(runId)))
          .findFirst();
    }

    @Override
    public Optional<Claim> claim(Scope scope, UUID runId, Instant now, Instant expires) {
      return Optional.empty();
    }

    @Override
    public boolean save(Claim claim, List<Map<String, Object>> rows, UUID fileId, boolean last) {
      return false;
    }

    @Override
    public void fail(Claim claim, String code) {}
  }
}
