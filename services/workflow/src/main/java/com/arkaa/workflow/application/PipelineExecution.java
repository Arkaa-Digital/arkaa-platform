package com.arkaa.workflow.application;

import com.arkaa.workflow.application.PipelineConnectors.Operation;
import com.arkaa.workflow.application.PipelineRunStore.Claim;
import com.arkaa.workflow.application.PipelineRunStore.Run;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

public final class PipelineExecution {
  private static final JsonMapper JSON = new JsonMapper();
  private final PipelineRunStore runs;
  private final PipelineDefinition definitions;
  private final PipelineConnectors connectors;
  private final TenantFileExport exports;
  private final PipelineExecutionAccess access;
  private final Clock clock;
  private final Duration lease;

  public PipelineExecution(
      PipelineRunStore runs,
      PipelineDefinition definitions,
      PipelineConnectors connectors,
      TenantFileExport exports,
      PipelineExecutionAccess access,
      Clock clock,
      Duration lease) {
    this.runs = Objects.requireNonNull(runs, "runs");
    this.definitions = Objects.requireNonNull(definitions, "definitions");
    this.connectors = Objects.requireNonNull(connectors, "connectors");
    this.exports = Objects.requireNonNull(exports, "exports");
    this.access = Objects.requireNonNull(access, "access");
    this.clock = Objects.requireNonNull(clock, "clock");
    if (lease == null || lease.isZero() || lease.isNegative()) {
      throw new IllegalArgumentException("The step lease must be positive");
    }
    this.lease = lease;
  }

  public Optional<Run> start(Scope scope, String code, int version, UUID request) {
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(request, "request");
    if (code == null || code.isBlank() || version < 1) {
      throw new IllegalArgumentException("A published pipeline code and version are required");
    }
    return access.permits(scope) ? runs.start(scope, code, version, request) : Optional.empty();
  }

  public void resume(Scope scope, UUID runId) {
    var current = claim(scope, runId);
    if (current.isEmpty()) {
      return;
    }

    String definition = current.orElseThrow().definition();
    PipelineDefinition.Compiled compiled;
    try {
      compiled = definitions.compile(scope.tenantId(), JSON.readTree(definition));
    } catch (RuntimeException failure) {
      runs.fail(current.orElseThrow(), "definition-invalid");
      return;
    }

    while (current.isPresent()) {
      var step = current.orElseThrow();
      StepResult result;
      try {
        if (!definition.equals(step.definition()) || !scope.equals(step.scope())) {
          throw new IllegalStateException("The checkpoint scope or definition changed");
        }
        if (!access.permits(step.scope())) {
          runs.fail(step, "step-failed");
          return;
        }
        result = execute(compiled, step);
      } catch (RuntimeException failure) {
        runs.fail(step, "step-failed");
        return;
      }

      boolean last = step.step() == compiled.size() - 1;
      try {
        if (!runs.save(step, result.rows(), result.fileId(), last) || last) {
          return;
        }
      } catch (IllegalArgumentException invalidCheckpoint) {
        runs.fail(step, "step-failed");
        return;
      }
      current = claim(scope, runId);
    }
  }

  private Optional<Claim> claim(Scope scope, UUID runId) {
    if (!access.permits(scope)) {
      return Optional.empty();
    }
    var now = clock.instant();
    return runs.claim(scope, runId, now, now.plus(lease));
  }

  private StepResult execute(PipelineDefinition.Compiled compiled, Claim claim) {
    int index = claim.step();
    String kind = compiled.kind(index);
    String name = compiled.connector(index);
    if (!name.isEmpty() && !definitions.permits(claim.scope().tenantId(), name, kind)) {
      throw new SecurityException("Pipeline connector operation denied");
    }

    var operation = new Operation(claim.scope(), claim.runId(), index, name);
    var rows = claim.rows();
    return switch (kind) {
      case "source" ->
          new StepResult(compiled.apply(index, connectors.source(operation), Map.of()), null);
      case "lookup" ->
          new StepResult(
              compiled.apply(index, rows, Map.of(name, connectors.lookup(operation, rows))), null);
      case "write" -> {
        connectors.write(operation, rows);
        yield new StepResult(rows, null);
      }
      case "dump-file" ->
          new StepResult(
              rows, Objects.requireNonNull(exports.store(operation, rows), "Export file"));
      default -> new StepResult(compiled.apply(index, rows, Map.of()), null);
    };
  }

  private record StepResult(List<Map<String, Object>> rows, UUID fileId) {}
}
