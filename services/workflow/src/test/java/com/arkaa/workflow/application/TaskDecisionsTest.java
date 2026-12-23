package com.arkaa.workflow.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.workflow.domain.TaskOutcome;
import java.util.ArrayList;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TaskDecisionsTest {
  @Test
  void refreshesRolesForEveryDecisionAndDropsUnconfirmedRoles() {
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var actor = UUID.randomUUID();
    var observed = new ArrayList<Set<String>>();
    var decisions =
        new TaskDecisions(
            (t, f, a) -> {
              assertEquals(tenant, t);
              assertEquals(facility, f);
              assertEquals(actor, a);
              return observed.isEmpty() ? Optional.of(Set.of("REVIEWER")) : Optional.empty();
            },
            (scope, task, outcome) -> observed.add(scope.roles()));
    var approval = new TaskOutcome(TaskOutcome.Kind.APPROVAL, TaskOutcome.Decision.APPROVE, null);
    assertTrue(decisions.decide(tenant, facility, actor, UUID.randomUUID(), approval));
    var complete =
        new TaskOutcome(TaskOutcome.Kind.HUMAN_TASK, TaskOutcome.Decision.COMPLETE, null);
    assertTrue(decisions.decide(tenant, facility, actor, UUID.randomUUID(), complete));
    assertEquals(java.util.List.of(Set.of("REVIEWER"), Set.of()), observed);
  }
}
