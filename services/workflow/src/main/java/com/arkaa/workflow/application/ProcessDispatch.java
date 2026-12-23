package com.arkaa.workflow.application;

import com.arkaa.workflow.domain.ProcessGraph;
import com.arkaa.workflow.domain.ProcessProgress;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Advances one ready step while leaving unfinished work available for another pass. */
public final class ProcessDispatch {
  public record Scope(UUID tenant, UUID facility, UUID run) {
    public Scope {
      Objects.requireNonNull(tenant, "tenant");
      Objects.requireNonNull(facility, "facility");
      Objects.requireNonNull(run, "run");
    }
  }

  public record Request(
      Scope scope, String step, ProcessGraph.Kind kind, List<String> compensations) {
    public Request {
      compensations = List.copyOf(compensations);
    }

    public Request(Scope scope, String step, ProcessGraph.Kind kind) {
      this(scope, step, kind, List.of());
    }
  }

  public record Completed(Boolean conditionResult) {}

  @FunctionalInterface
  public interface Handler {
    /** Deduplicate by scope and step. Return empty while the step is waiting. */
    Optional<Completed> dispatch(Request request);
  }

  private final Handler handler;

  public ProcessDispatch(Handler handler) {
    this.handler = Objects.requireNonNull(handler, "handler");
  }

  public ProcessProgress advance(Scope scope, ProcessProgress progress) {
    for (String step : progress.ready()) {
      var kind = progress.kind(step);
      var result =
          switch (kind) {
            case PARALLEL, END -> Optional.of(new Completed(null));
            case COMPENSATE ->
                handler.dispatch(new Request(scope, step, kind, progress.compensations()));
            default -> handler.dispatch(new Request(scope, step, kind));
          };
      if (result.isPresent()) {
        return progress.complete(step, result.orElseThrow().conditionResult());
      }
    }
    return progress;
  }
}
