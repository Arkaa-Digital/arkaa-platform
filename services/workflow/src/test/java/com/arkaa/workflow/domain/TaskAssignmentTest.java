package com.arkaa.workflow.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TaskAssignmentTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID ASSIGNEE = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();

  @Test
  void visibleTo_directAssignment_requiresMatchingTenantAndUser() {
    var assignment = new TaskAssignment(TENANT, ASSIGNEE, null);
    assertTrue(assignment.visibleTo(TENANT, ASSIGNEE, Set.of()));
    assertFalse(assignment.visibleTo(TENANT, OTHER, Set.of("APPROVER")));
    assertFalse(assignment.visibleTo(OTHER, ASSIGNEE, Set.of()));
  }

  @Test
  void visibleTo_roleAssignment_requiresTheCurrentTenantRole() {
    var assignment = new TaskAssignment(TENANT, null, "APPROVER");
    assertTrue(assignment.visibleTo(TENANT, OTHER, Set.of("APPROVER")));
    assertFalse(assignment.visibleTo(TENANT, OTHER, Set.of("REQUESTER")));
    assertFalse(assignment.visibleTo(OTHER, OTHER, Set.of("APPROVER")));
  }

  @Test
  void canApprove_requesterCannotApproveOwnTask() {
    var assignment = new TaskAssignment(TENANT, null, "APPROVER");
    assertFalse(assignment.canApprove(TENANT, ASSIGNEE, Set.of("APPROVER"), ASSIGNEE));
    assertTrue(assignment.canApprove(TENANT, OTHER, Set.of("APPROVER"), ASSIGNEE));
    assertFalse(assignment.canApprove(TENANT, OTHER, Set.of("REQUESTER"), ASSIGNEE));
  }
}
