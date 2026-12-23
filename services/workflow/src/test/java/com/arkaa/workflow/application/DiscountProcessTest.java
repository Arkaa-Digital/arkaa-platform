package com.arkaa.workflow.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.workflow.domain.TaskOutcome.Decision;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DiscountProcessTest {
  @Test
  void waitsForDecisionAndDeliversOnlyTheRecordedOutcome() {
    var scope = new ProcessDispatch.Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    var requester = UUID.randomUUID();
    var task = UUID.randomUUID();
    var outcomes = new ArrayList<Decision>();
    var decisions = new ArrayList<Decision>();
    var process =
        new DiscountProcess(
            requester,
            task,
            BigDecimal.valueOf(15),
            Instant.EPOCH,
            (request, id, actor, route) -> {
              assertEquals(scope, request.scope());
              assertEquals(requester, actor);
              assertEquals(task, id);
              assertEquals("BILLING_MANAGER", route.role().name());
              return decisions.stream().findFirst();
            },
            (request, result) -> outcomes.add(result));
    var dispatch = new ProcessDispatch(process);
    var pending = dispatch.advance(scope, DiscountProcess.definition().start());
    assertSame(pending, dispatch.advance(scope, pending));
    assertTrue(outcomes.isEmpty());
    decisions.add(Decision.REJECT);
    var decided = dispatch.advance(scope, pending);
    var restored = DiscountProcess.definition().restore(decided.checkpoint());
    var notified = dispatch.advance(scope, restored);
    assertEquals(java.util.List.of(Decision.REJECT), outcomes);
    assertTrue(dispatch.advance(scope, notified).finished());
  }

  @Test
  void automaticRouteCreatesNoTask() {
    var scope = new ProcessDispatch.Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    var outcomes = new ArrayList<Decision>();
    var process =
        new DiscountProcess(
            UUID.randomUUID(),
            UUID.randomUUID(),
            BigDecimal.ONE,
            Instant.EPOCH,
            (request, id, actor, route) -> {
              throw new AssertionError();
            },
            (request, result) -> outcomes.add(result));
    var dispatch = new ProcessDispatch(process);
    var routed = dispatch.advance(scope, DiscountProcess.definition().start());
    dispatch.advance(scope, routed);
    assertEquals(java.util.List.of(Decision.APPROVE), outcomes);
  }
}
