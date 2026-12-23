package com.arkaa.workflow.adapter.in.web;

import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.workflow.application.FacilityTaskRoles;
import com.arkaa.workflow.application.TaskInbox;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
final class TaskInboxController {
  private final TaskInbox inbox;
  private final ObjectProvider<FacilityTaskRoles> directory;

  TaskInboxController(TaskInbox inbox, ObjectProvider<FacilityTaskRoles> directory) {
    this.inbox = inbox;
    this.directory = directory;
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

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail invalidPage() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid task inbox page");
  }
}
