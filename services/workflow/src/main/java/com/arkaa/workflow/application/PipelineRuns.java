package com.arkaa.workflow.application;

import com.arkaa.workflow.application.PipelineRunStore.Run;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Starts and reads the caller's pipeline runs; an empty result hides what they may not see. */
public final class PipelineRuns {
  private final PipelineRunStore store;
  private final PipelineExecutionAccess access;

  public PipelineRuns(PipelineRunStore store, PipelineExecutionAccess access) {
    this.store = Objects.requireNonNull(store, "store");
    this.access = Objects.requireNonNull(access, "access");
  }

  public Optional<Run> start(Scope scope, String code, int version, UUID request) {
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(request, "request");
    if (code == null || code.isBlank() || code.length() > 64 || version < 1) {
      throw new IllegalArgumentException("A published pipeline code and version are required");
    }
    return access.permits(scope) ? store.start(scope, code, version, request) : Optional.empty();
  }

  public Optional<Run> find(Scope scope, UUID runId) {
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(runId, "runId");
    return access.permits(scope) ? store.find(scope, runId) : Optional.empty();
  }
}
