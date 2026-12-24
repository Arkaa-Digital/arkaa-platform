package com.arkaa.workflow.adapter.in.web;

import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.workflow.application.FacilityTaskRoles;
import com.arkaa.workflow.application.TaskDecisions;
import com.arkaa.workflow.application.TaskInbox;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
final class TaskInboxController {
  private final TaskInbox inbox;
  private final ObjectProvider<FacilityTaskRoles> directory;
  private final TaskDecisions decisions;

  TaskInboxController(
      TaskInbox inbox, ObjectProvider<FacilityTaskRoles> directory, TaskDecisions decisions) {
    this.inbox = inbox;
    this.directory = directory;
    this.decisions = decisions;
  }

  @GetMapping({"/api/v1/workflow-tasks", "/api/workflow/v1/tasks"})
  ResponseEntity<TaskInbox.Page> list(
      @RequestParam(required = false) TaskInbox.Assignment assignment,
      @RequestParam(required = false) String cursor,
      @RequestParam(defaultValue = "25") int limit) {
    var request = RequestDataScope.require();
    var tenant = request.tenant().tenantId();
    var facility = request.facility().facilityId();
    var actor = request.actorId();
    Optional<Set<String>> roles = Optional.empty();
    if (assignment != TaskInbox.Assignment.USER) {
      var source = directory.getIfAvailable();
      if (source != null) {
        roles = source.confirmed(tenant, facility, actor);
      }
    }
    if (assignment == TaskInbox.Assignment.ROLE && roles.isEmpty()) {
      throw new AccessDeniedException("Current task roles could not be confirmed");
    }
    var scope = new TaskInbox.Scope(tenant, facility, actor, roles.orElseGet(Set::of));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(inbox.list(scope, assignment, cursor, limit));
  }

  /** Complete, approve or reject a task assigned to the caller or their confirmed roles. */
  @PostMapping("/api/workflow/v1/tasks/{taskId}/decision")
  ResponseEntity<Void> decide(@PathVariable UUID taskId, @RequestBody TaskDecisionRequest body) {
    return decide(decisions, RequestDataScope.require(), taskId, body);
  }

  /**
   * Every refusal (unknown, already decided, not assigned, or the caller's own request) answers
   * 404, so the endpoint never reveals a task to someone it is not assigned to.
   */
  static ResponseEntity<Void> decide(
      TaskDecisions decisions, RequestDataScope request, UUID task, TaskDecisionRequest body) {
    var outcome = body.outcome();
    var recorded =
        decisions.decide(
            request.tenant().tenantId(),
            request.facility().facilityId(),
            request.actorId(),
            task,
            outcome);
    if (!recorded) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail invalidRequest() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid task request");
  }
}
