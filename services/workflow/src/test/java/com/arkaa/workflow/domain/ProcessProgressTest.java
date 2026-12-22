package com.arkaa.workflow.domain;

import static com.arkaa.workflow.domain.ProcessGraph.Kind.APPROVAL;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.CONDITION;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.END;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.NOTIFY;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.PARALLEL;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.TIMER;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.WAIT_EVENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.workflow.domain.ProcessGraph.Step;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProcessProgressTest {
  private final ProcessGraph graph =
      new ProcessGraph(
          "condition",
          Map.of(
              "condition", new Step(CONDITION, List.of("parallel", "join"), null),
              "parallel", new Step(PARALLEL, List.of("approval", "timer"), null),
              "approval", new Step(APPROVAL, List.of("join"), "cancel-approval"),
              "timer", new Step(TIMER, List.of("event"), null),
              "event", new Step(WAIT_EVENT, List.of("join"), null),
              "join", new Step(NOTIFY, List.of("end"), "withdraw-notice"),
              "end", new Step(END, List.of(), null)));

  @Test
  void complete_parallelStepsWaitForBothPathsAndJoinOnce() {
    var progress = graph.start().complete("condition", true).complete("parallel", null);
    assertEquals(List.of("approval", "timer"), progress.ready());
    progress = progress.complete("approval", null);
    assertEquals(List.of("timer"), progress.ready());
    var blocked = progress;
    assertThrows(IllegalStateException.class, () -> blocked.complete("join", null));

    progress = progress.complete("timer", null).complete("event", null);
    assertEquals(List.of("join"), progress.ready());
    progress = progress.complete("join", null).complete("end", null);
    assertTrue(progress.finished());
    assertEquals(List.of("withdraw-notice", "cancel-approval"), progress.compensations());
  }

  @Test
  void complete_unselectedConditionalPathDoesNotDelayTheJoin() {
    var progress = graph.start().complete("condition", false);
    assertEquals(List.of("join"), progress.ready());
    assertTrue(progress.complete("join", null).complete("end", null).finished());
  }

  @Test
  void complete_repeatedSignalCannotAdvanceOrCompensateTwice() {
    var initial = graph.start();
    var progress = initial.complete("condition", false).complete("join", null);
    assertEquals(List.of("condition"), initial.ready());
    assertThrows(IllegalStateException.class, () -> progress.complete("join", null));
    assertEquals(List.of("withdraw-notice"), progress.compensations());
  }

  @Test
  void restore_replaysDecisionsAndKeepsUnfinishedBranchesReady() {
    var before =
        graph
            .start()
            .complete("condition", true)
            .complete("parallel", null)
            .complete("approval", null);

    var restored = graph.restore(before.checkpoint());

    assertEquals(List.of("timer"), restored.ready());
    assertEquals(before.compensations(), restored.compensations());
    assertEquals(List.of("join"), restored.complete("timer", null).complete("event", null).ready());
  }

  @Test
  void restore_rejectsImpossibleCompletionOrder() {
    var forged = List.of(new ProcessProgress.Completion("approval", null));
    assertThrows(IllegalStateException.class, () -> graph.restore(forged));
  }
}
