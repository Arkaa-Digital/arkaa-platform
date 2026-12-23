package com.arkaa.workflow.application;

import com.arkaa.workflow.domain.ProcessGraph;
import com.arkaa.workflow.domain.ProcessProgress.Completion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class ProcessRunWorker {
  public enum Result {
    ABSENT,
    ADVANCED,
    WAITING,
    FINISHED,
    STALE
  }

  public record Run(ProcessDispatch.Scope scope, UUID actor) {
    public Run {
      Objects.requireNonNull(scope, "scope");
      Objects.requireNonNull(actor, "actor");
    }
  }

  public record Checkpoint(UUID definitionVersion, long version, List<Completion> completions) {
    public Checkpoint {
      completions = List.copyOf(completions);
    }
  }

  public interface Checkpoints {
    Optional<Checkpoint> find(Run run);

    boolean save(Run run, long expectedVersion, List<Completion> completions);
  }

  @FunctionalInterface
  public interface Definitions {
    ProcessGraph load(ProcessDispatch.Scope scope, UUID version);
  }

  private final Checkpoints checkpoints;
  private final Definitions definitions;
  private final ProcessDispatch dispatch;

  public ProcessRunWorker(
      Checkpoints checkpoints, Definitions definitions, ProcessDispatch dispatch) {
    this.checkpoints = Objects.requireNonNull(checkpoints, "checkpoints");
    this.definitions = Objects.requireNonNull(definitions, "definitions");
    this.dispatch = Objects.requireNonNull(dispatch, "dispatch");
  }

  public Result advance(Run run) {
    var current = checkpoints.find(run);
    if (current.isEmpty()) {
      return Result.ABSENT;
    }
    var checkpoint = current.orElseThrow();
    var scope = run.scope();
    var previous =
        definitions.load(scope, checkpoint.definitionVersion()).restore(checkpoint.completions());
    if (previous.finished()) {
      return Result.FINISHED;
    }
    var next = dispatch.advance(scope, previous);
    if (next == previous) {
      return Result.WAITING;
    }
    return checkpoints.save(run, checkpoint.version(), next.checkpoint())
        ? Result.ADVANCED
        : Result.STALE;
  }
}
