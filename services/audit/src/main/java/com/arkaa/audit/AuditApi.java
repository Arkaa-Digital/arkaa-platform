package com.arkaa.audit;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/audit")
@org.springframework.context.annotation.Import(AuditQueries.class)
public class AuditApi {
  private final AuditQueries service;

  public AuditApi(AuditQueries service) {
    this.service = service;
  }

  @GetMapping("/records/{entityType}/{entityId}/history")
  public AuditQueries.Page history(
      @PathVariable String entityType,
      @PathVariable UUID entityId,
      @RequestParam(required = false) String cursor) {
    return service.history(entityType, entityId, cursor);
  }

  @GetMapping("/events")
  public AuditQueries.Page events(
      @RequestParam LocalDate from,
      @RequestParam LocalDate to,
      @RequestParam(required = false) String moduleCode,
      @RequestParam(required = false) UUID actorUserId,
      @RequestParam(required = false) List<String> action,
      @RequestParam(required = false) String entityType,
      @RequestParam(required = false) UUID entityId,
      @RequestParam(required = false) String cursor) {
    return service.events(from, to, moduleCode, actorUserId, action, entityType, entityId, cursor);
  }

  @PostMapping("/exports")
  @ResponseStatus(HttpStatus.CREATED)
  public Map<String, UUID> export(@RequestBody AuditQueries.Export request) {
    return service.export(request);
  }

  @PostMapping("/exports/{exportId}/check")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void checkExport(
      @PathVariable UUID exportId, @RequestBody AuditQueries.ExportCheck request) {
    service.checkExport(exportId, request);
  }

  @org.springframework.web.bind.annotation.ExceptionHandler(ResponseStatusException.class)
  public org.springframework.http.ProblemDetail problem(ResponseStatusException failure) {
    return failure.getBody();
  }
}
