package com.arkaa.workflow.application;

import com.arkaa.workflow.domain.TaskOutcome;
import java.util.Set;
import java.util.UUID;

public record TaskDecisions(FacilityTaskRoles directory, Store store) {
  @FunctionalInterface
  public interface Store {
    boolean decide(TaskInbox.Scope scope, UUID task, TaskOutcome outcome);
  }

  public boolean decide(UUID tenant, UUID facility, UUID actor, UUID task, TaskOutcome outcome) {
    var roles = directory.confirmed(tenant, facility, actor).orElseGet(Set::of);
    if (outcome.kind() == TaskOutcome.Kind.APPROVAL && roles.isEmpty()) {
      return false;
    }
    return store.decide(new TaskInbox.Scope(tenant, facility, actor, roles), task, outcome);
  }
}
