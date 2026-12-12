package com.arkaa.workflow.domain;

import static com.arkaa.workflow.domain.ProcessGraph.Kind.APPROVAL;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.CONDITION;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.END;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.NOTIFY;
import static com.arkaa.workflow.domain.ProcessGraph.Kind.PARALLEL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.workflow.domain.ProcessGraph.Step;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProcessGraphTest {
  @Test
  void selectsExactlyOneConditionBranchAndStartsAllParallelBranches() {
    var graph = graph();
    assertEquals(List.of("fork"), graph.successors("condition", true));
    assertEquals(List.of("end"), graph.successors("condition", false));
    assertEquals(List.of("approval", "notify"), graph.successors("fork", null));
    assertEquals(List.of("end"), graph.successors("approval", null));
    assertEquals(List.of(), graph.successors("end", null));
    assertThrows(IllegalArgumentException.class, () -> graph.successors("condition", null));
    assertThrows(IllegalArgumentException.class, () -> graph.successors("fork", true));
    assertThrows(IllegalArgumentException.class, () -> graph.successors("missing", null));
  }

  @Test
  void compensatesOnlyCompletedStepsInReverseCompletionOrder() {
    var graph = graph();
    assertEquals(
        List.of("withdraw-notice", "cancel-approval"),
        graph.compensations(List.of("condition", "approval", "notify")));
    assertEquals(List.of("cancel-approval"), graph.compensations(List.of("approval")));
    assertThrows(
        IllegalArgumentException.class, () -> graph.compensations(List.of("approval", "approval")));
  }

  @Test
  void refusesDefinitionShapesThatCannotFinish() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new ProcessGraph("a", Map.of("a", new Step(NOTIFY, List.of("missing"), null))));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ProcessGraph("a", Map.of("a", new Step(NOTIFY, List.of("a"), null))));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ProcessGraph("absent", Map.of("end", new Step(END, List.of(), null))));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new ProcessGraph(
                "a",
                Map.of(
                    "a",
                    new Step(END, List.of(), null),
                    "unreachable",
                    new Step(END, List.of(), null))));
    assertThrows(IllegalArgumentException.class, () -> new Step(CONDITION, List.of("end"), null));
    assertThrows(
        IllegalArgumentException.class, () -> new Step(PARALLEL, List.of("end", "end"), null));
    assertThrows(IllegalArgumentException.class, () -> new Step(END, List.of("a"), null));
    assertThrows(IllegalArgumentException.class, () -> new Step(NOTIFY, List.of(), null));
  }

  private static ProcessGraph graph() {
    return new ProcessGraph(
        "condition",
        Map.of(
            "condition", new Step(CONDITION, List.of("fork", "end"), null),
            "fork", new Step(PARALLEL, List.of("approval", "notify"), null),
            "approval", new Step(APPROVAL, List.of("end"), "cancel-approval"),
            "notify", new Step(NOTIFY, List.of("end"), "withdraw-notice"),
            "end", new Step(END, List.of(), null)));
  }
}
