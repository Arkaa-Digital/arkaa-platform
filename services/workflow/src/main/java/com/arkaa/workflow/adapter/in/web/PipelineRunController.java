package com.arkaa.workflow.adapter.in.web;

import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.workflow.application.PipelineRunStore.Run;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import com.arkaa.workflow.application.PipelineRuns;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Run start and read for HUB-S03; without a configured run store every run is hidden. */
@RestController
@RequestMapping("/api/workflow/v1")
@PreAuthorize(
    "T(com.arkaa.workflow.adapter.in.web.PipelineController).tenantPermission('HUB.PIPELINE.RUN')")
public class PipelineRunController {
  private final ObjectProvider<PipelineRuns> runs;

  public PipelineRunController(ObjectProvider<PipelineRuns> runs) {
    this.runs = runs;
  }

  @PostMapping("/pipelines/{code}/versions/{version}/runs")
  public ResponseEntity<Run> start(
      @PathVariable String code,
      @PathVariable int version,
      @RequestHeader("Idempotency-Key") String key) {
    var request = requestKey(key);
    var queued = service().start(scope(), code, version, request);
    var run = queued.orElseThrow(PipelineRunController::missing);
    return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(run);
  }

  @GetMapping("/pipeline-runs/{runId}")
  public ResponseEntity<Run> get(@PathVariable UUID runId) {
    var run = service().find(scope(), runId).orElseThrow(PipelineRunController::missing);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(run);
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ProblemDetail invalid() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid run request");
  }

  private PipelineRuns service() {
    var service = runs.getIfAvailable();
    if (service == null) {
      throw missing();
    }
    return service;
  }

  private static Scope scope() {
    var request = RequestDataScope.require();
    return new Scope(
        request.tenant().tenantId(), request.facility().facilityId(), request.actorId());
  }

  private static UUID requestKey(String key) {
    try {
      return UUID.fromString(key);
    } catch (IllegalArgumentException invalid) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid request key");
    }
  }

  private static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND);
  }
}
