package com.arkaa.workflow.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.workflow.application.TaskDecisions;
import com.arkaa.workflow.application.TaskInbox;
import com.arkaa.workflow.domain.TaskOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class TaskDecisionEndpointTest {
  private final UUID tenant = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private final UUID task = UUID.randomUUID();
  private final List<Recorded> recorded = new ArrayList<>();

  private record Recorded(TaskInbox.Scope scope, UUID task, TaskOutcome outcome) {}

  private TaskDecisions decisions(boolean applied) {
    return new TaskDecisions(
        (t, f, a) -> Optional.of(Set.of("BILLING_MANAGER")),
        (scope, id, outcome) -> {
          recorded.add(new Recorded(scope, id, outcome));
          return applied;
        });
  }

  private RequestDataScope scope() {
    return new RequestDataScope(
        new TenantContext(tenant), new FacilityContext(facility), actor, null, Map.of());
  }

  @Test
  void recordsADecisionInTheCallersTenantAndFacilityWithTheKindTakenFromTheDecision() {
    var response =
        TaskInboxController.decide(
            decisions(true), scope(), task, new TaskDecisionRequest("APPROVE", null));

    assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
    var only = recorded.getFirst();
    var expected = new TaskInbox.Scope(tenant, facility, actor, Set.of("BILLING_MANAGER"));
    assertEquals(expected, only.scope());
    assertEquals(task, only.task());
    assertEquals(TaskOutcome.Kind.APPROVAL, only.outcome().kind());
    assertEquals(TaskOutcome.Decision.APPROVE, only.outcome().decision());
    assertNull(only.outcome().comment());
  }

  @Test
  void completeIsAHumanTaskAndRejectKeepsItsComment() {
    TaskInboxController.decide(
        decisions(true), scope(), task, new TaskDecisionRequest("COMPLETE", null));
    TaskInboxController.decide(
        decisions(true), scope(), task, new TaskDecisionRequest("REJECT", "  Discount too high "));

    assertEquals(TaskOutcome.Kind.HUMAN_TASK, recorded.get(0).outcome().kind());
    assertEquals(TaskOutcome.Kind.APPROVAL, recorded.get(1).outcome().kind());
    assertEquals("Discount too high", recorded.get(1).outcome().comment());
  }

  @Test
  void everyRefusalAnswersNotFoundSoTaskExistenceIsNotRevealed() {
    var request = new TaskDecisionRequest("COMPLETE", null);
    var refused =
        assertThrows(
            ResponseStatusException.class,
            () -> TaskInboxController.decide(decisions(false), scope(), task, request));
    assertEquals(HttpStatus.NOT_FOUND, refused.getStatusCode());
  }

  @Test
  void rejectsAnInvalidBodyBeforeAnythingIsRecorded() {
    var invalidBodies =
        List.of(
            new TaskDecisionRequest(null, null),
            new TaskDecisionRequest("approve", null),
            new TaskDecisionRequest("DELETE", null),
            new TaskDecisionRequest("REJECT", null),
            new TaskDecisionRequest("REJECT", "   "),
            new TaskDecisionRequest("APPROVE", "x".repeat(TaskDecisionRequest.MAX_COMMENT + 1)));
    for (var invalid : invalidBodies) {
      assertThrows(
          IllegalArgumentException.class,
          () -> TaskInboxController.decide(decisions(true), scope(), task, invalid),
          String.valueOf(invalid));
    }
    assertEquals(List.of(), recorded);
  }

  @Test
  void acceptsACommentOfTheMaximumLength() {
    var comment = "x".repeat(TaskDecisionRequest.MAX_COMMENT);
    TaskInboxController.decide(
        decisions(true), scope(), task, new TaskDecisionRequest("APPROVE", comment));
    assertEquals(comment, recorded.getFirst().outcome().comment());
  }
}
