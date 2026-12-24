package com.arkaa.workflow.adapter.in.web;

import com.arkaa.workflow.domain.TaskOutcome;

/** Body of a task decision; the task kind follows from the decision, never from the caller. */
public record TaskDecisionRequest(String decision, String comment) {
  public static final int MAX_COMMENT = 1000;

  TaskOutcome outcome() {
    if (decision == null) {
      throw new IllegalArgumentException("A decision is required");
    }
    var chosen =
        switch (decision) {
          case "COMPLETE" -> TaskOutcome.Decision.COMPLETE;
          case "APPROVE" -> TaskOutcome.Decision.APPROVE;
          case "REJECT" -> TaskOutcome.Decision.REJECT;
          default -> throw new IllegalArgumentException("Unknown decision");
        };
    if (comment != null && comment.strip().length() > MAX_COMMENT) {
      throw new IllegalArgumentException("Comment is too long");
    }
    var kind =
        chosen == TaskOutcome.Decision.COMPLETE
            ? TaskOutcome.Kind.HUMAN_TASK
            : TaskOutcome.Kind.APPROVAL;
    return new TaskOutcome(kind, chosen, comment);
  }
}
