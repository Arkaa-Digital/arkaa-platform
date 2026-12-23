package com.arkaa.workflow.domain;

import static com.arkaa.workflow.domain.ProcessGraph.Kind.END;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.HUMAN_TASK;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.NOTIFY;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.PARALLEL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.workflow.application.ProcessDispatch;
import com.arkaa.workflow.domain.ProcessGraph.Step;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProcessDispatchTest {
  @Test
  void passesCompensationsFromRestoredHistoryInReverseOrder() {
    var graph =
        new ProcessGraph(
            "task",
            Map.of(
                "task", new Step(HUMAN_TASK, List.of("notice"), "release"),
                "notice", new Step(NOTIFY, List.of("undo"), "withdraw"),
                "undo", new Step(ProcessGraph.Kind.COMPENSATE, List.of("end"), null),
                "end", new Step(END, List.of(), null)));
    var done = graph.start().complete("task", null).complete("notice", null);
    var scope = new ProcessDispatch.Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    var dispatch =
        new ProcessDispatch(request -> {
          assertEquals(List.of("withdraw", "release"), request.compensations());
          return Optional.of(new ProcessDispatch.Completed(null));
        });
    assertEquals(List.of("end"), dispatch.advance(scope, graph.restore(done.checkpoint())).ready());
  }

  @Test
  void advance_structuralStepsNeedNoExternalHandler() {
    var graph =
        new ProcessGraph(
            "parallel",
            Map.of(
                "parallel", new Step(PARALLEL, List.of("left", "right"), null),
                "left", new Step(END, List.of(), null),
                "right", new Step(END, List.of(), null)));
    var scope = new ProcessDispatch.Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    var dispatch =
        new ProcessDispatch(request -> {
          throw new AssertionError("Unexpected external dispatch: " + request.step());
        });

    var split = dispatch.advance(scope, graph.start());
    assertEquals(List.of("left", "right"), split.ready());

    var finished = dispatch.advance(scope, dispatch.advance(scope, split));
    assertTrue(finished.finished());
    assertEquals(finished.checkpoint(), graph.restore(finished.checkpoint()).checkpoint());
  }

  @Test
  void advance_pendingTaskDoesNotBlockIndependentBranch() {
    var graph =
        new ProcessGraph(
            "parallel",
            Map.of(
                "parallel", new Step(PARALLEL, List.of("task", "notice"), null),
                "task", new Step(HUMAN_TASK, List.of("end"), null),
                "notice", new Step(NOTIFY, List.of("end"), null),
                "end", new Step(END, List.of(), null)));
    var progress = graph.start().complete("parallel", null);
    var requests = new ArrayList<ProcessDispatch.Request>();
    var run = UUID.randomUUID();
    var scope = new ProcessDispatch.Scope(UUID.randomUUID(), UUID.randomUUID(), run);
    var dispatch =
        new ProcessDispatch(request -> {
          requests.add(request);
          return request.kind() == HUMAN_TASK
              ? Optional.empty()
              : Optional.of(new ProcessDispatch.Completed(null));
        });

    var advanced = dispatch.advance(scope, progress);
    assertEquals(List.of("task"), advanced.ready());
    assertEquals(
        List.of(
            new ProcessDispatch.Request(scope, "task", HUMAN_TASK),
            new ProcessDispatch.Request(scope, "notice", NOTIFY)),
        requests);
    var replayed = graph.restore(advanced.checkpoint());
    assertEquals(advanced.checkpoint(), dispatch.advance(scope, replayed).checkpoint());
    assertEquals(requests.getFirst(), requests.getLast());
  }
}
