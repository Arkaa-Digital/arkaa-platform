package com.arkaa.workflow.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.arkaa.workflow.application.ProcessRunWorker.Checkpoint;
import com.arkaa.workflow.application.ProcessRunWorker.Run;
import com.arkaa.workflow.domain.ProcessGraph;
import com.arkaa.workflow.domain.ProcessProgress.Completion;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProcessRunWorkerTest {
  private final Run run =
      new Run(
          new ProcessDispatch.Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
          UUID.randomUUID());
  private final UUID definition = UUID.randomUUID();
  private final ProcessGraph graph =
      new ProcessGraph(
          "notify",
          Map.of(
              "notify", new ProcessGraph.Step(ProcessGraph.Kind.NOTIFY, List.of("end"), null),
              "end", new ProcessGraph.Step(ProcessGraph.Kind.END, List.of(), null)));

  @Test
  void advance_restoresThePinnedVersionAndCheckpointsProgress() {
    var store = new FixtureStore();
    var worker =
        new ProcessRunWorker(
            store,
            (scope, version) -> {
              assertEquals(run.scope(), scope);
              assertEquals(definition, version);
              return graph;
            },
            new ProcessDispatch(request -> Optional.of(new ProcessDispatch.Completed(null))));

    assertEquals(ProcessRunWorker.Result.ADVANCED, worker.advance(run));
    assertEquals(List.of(new Completion("notify", null)), store.checkpoint.completions());
  }

  @Test
  void advance_waitingDoesNotWriteAndVersionConflictIsReported() {
    var store = new FixtureStore();
    var waiting =
        new ProcessRunWorker(
            store, (scope, version) -> graph, new ProcessDispatch(request -> Optional.empty()));
    assertEquals(ProcessRunWorker.Result.WAITING, waiting.advance(run));
    assertFalse(store.saved);

    store.conflict = true;
    var active =
        new ProcessRunWorker(
            store,
            (scope, version) -> graph,
            new ProcessDispatch(request -> Optional.of(new ProcessDispatch.Completed(null))));
    assertEquals(ProcessRunWorker.Result.STALE, active.advance(run));
  }

  @Test
  void advance_finishedOrMissingRunDoesNotDispatch() {
    var store = new FixtureStore();
    var worker =
        new ProcessRunWorker(
            store,
            (scope, version) -> graph,
            new ProcessDispatch(request -> {
              throw new AssertionError("No step should run");
            }));
    store.checkpoint =
        new Checkpoint(
            definition, 3, List.of(new Completion("notify", null), new Completion("end", null)));
    assertEquals(ProcessRunWorker.Result.FINISHED, worker.advance(run));
    store.checkpoint = null;
    assertEquals(ProcessRunWorker.Result.ABSENT, worker.advance(run));
    assertFalse(store.saved);
  }

  private final class FixtureStore implements ProcessRunWorker.Checkpoints {
    private Checkpoint checkpoint = new Checkpoint(definition, 3, List.of());
    private boolean saved;
    private boolean conflict;

    @Override
    public Optional<Checkpoint> find(Run request) {
      assertEquals(run, request);
      return Optional.ofNullable(checkpoint);
    }

    @Override
    public boolean save(Run request, long expectedVersion, List<Completion> completions) {
      assertEquals(run, request);
      assertEquals(3L, expectedVersion);
      saved = true;
      if (conflict) {
        return false;
      }
      checkpoint = new Checkpoint(definition, 4, completions);
      return true;
    }
  }
}
