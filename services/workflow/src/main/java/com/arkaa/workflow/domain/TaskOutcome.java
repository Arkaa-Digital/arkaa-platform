package com.arkaa.workflow.domain;

import java.util.Objects;

public record TaskOutcome(Kind kind, Decision decision, String comment) {
  public enum Kind {
    HUMAN_TASK,
    APPROVAL
  }

  public enum Decision {
    COMPLETE,
    APPROVE,
    REJECT
  }

  public TaskOutcome {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(decision, "decision");
    if ((kind == Kind.HUMAN_TASK) != (decision == Decision.COMPLETE)) {
      throw new IllegalArgumentException("The decision is not allowed for this task");
    }
    comment = comment == null ? null : comment.strip();
    if (decision == Decision.REJECT && (comment == null || comment.isEmpty())) {
      throw new IllegalArgumentException("Rejection requires a comment");
    }
  }
}
