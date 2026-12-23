package com.arkaa.workflow.domain;

import static com.arkaa.workflow.domain.TaskOutcome.Decision.APPROVE;
import static com.arkaa.workflow.domain.TaskOutcome.Decision.COMPLETE;
import static com.arkaa.workflow.domain.TaskOutcome.Decision.REJECT;
import static com.arkaa.workflow.domain.TaskOutcome.Kind.APPROVAL;
import static com.arkaa.workflow.domain.TaskOutcome.Kind.HUMAN_TASK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class TaskOutcomeTest {
  @Test
  void record_approval_requiresAnApprovalOrRejectionDecision() {
    assertEquals(APPROVE, new TaskOutcome(APPROVAL, APPROVE, null).decision());
    assertThrows(IllegalArgumentException.class, () -> new TaskOutcome(APPROVAL, COMPLETE, null));
  }

  @Test
  void record_rejection_requiresAReason() {
    assertThrows(IllegalArgumentException.class, () -> new TaskOutcome(APPROVAL, REJECT, " "));
    assertEquals("Outside limit", new TaskOutcome(APPROVAL, REJECT, " Outside limit ").comment());
  }

  @Test
  void record_humanTask_supportsCompletionOnly() {
    assertEquals(COMPLETE, new TaskOutcome(HUMAN_TASK, COMPLETE, null).decision());
    assertThrows(IllegalArgumentException.class, () -> new TaskOutcome(HUMAN_TASK, APPROVE, null));
  }
}
