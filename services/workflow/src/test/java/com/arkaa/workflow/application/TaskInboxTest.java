package com.arkaa.workflow.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.workflow.domain.TaskOutcome.Kind;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TaskInboxTest {
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID FACILITY = new UUID(0, 2);
  private static final UUID ACTOR = new UUID(0, 3);
  private static final Instant DUE = Instant.parse("2026-12-12T08:00:00Z");
  private static final TaskInbox.Scope SCOPE =
      new TaskInbox.Scope(TENANT, FACILITY, ACTOR, Set.of("BILLING_MANAGER"));

  @Test
  void returnsAKeysetCursorOnlyWhenThereIsAnotherTask() {
    var first = new TaskInbox.Item(new UUID(0, 4), Kind.APPROVAL, DUE);
    var second = new TaskInbox.Item(new UUID(0, 5), Kind.HUMAN_TASK, DUE);

    var inbox =
        new TaskInbox((scope, assignment, after, limit) -> {
          assertEquals(SCOPE, scope);
          assertEquals(TaskInbox.Assignment.ROLE, assignment);
          assertEquals(2, limit);
          return after == null ? List.of(first, second) : List.of(second);
        });
    var page = inbox.list(SCOPE, TaskInbox.Assignment.ROLE, null, 1);
    assertEquals(List.of(first), page.items());
    var next = inbox.list(SCOPE, TaskInbox.Assignment.ROLE, page.nextCursor(), 1);
    assertEquals(List.of(second), next.items());
    assertNull(next.nextCursor());
  }

  @Test
  void refusesInvalidCursorOrPageLimitsBeforeReading() {
    var inbox =
        new TaskInbox((scope, assignment, after, limit) -> {
          throw new AssertionError("Invalid requests must not reach the store");
        });
    assertThrows(IllegalArgumentException.class, () -> inbox.list(SCOPE, null, "invalid", 1));
    assertThrows(IllegalArgumentException.class, () -> inbox.list(SCOPE, null, null, 0));
    assertThrows(IllegalArgumentException.class, () -> inbox.list(SCOPE, null, null, 101));
  }
}
