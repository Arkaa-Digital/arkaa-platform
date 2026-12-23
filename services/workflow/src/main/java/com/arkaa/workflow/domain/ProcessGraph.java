package com.arkaa.workflow.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Validates process control flow before a run starts. */
public final class ProcessGraph {
  public enum Kind {
    CONDITION,
    PARALLEL,
    HUMAN_TASK,
    APPROVAL,
    WAIT_EVENT,
    TIMER,
    NOTIFY,
    COMPENSATE,
    END
  }

  public record Step(Kind kind, List<String> next, String compensation) {
    public Step {
      Objects.requireNonNull(kind, "kind");
      next = List.copyOf(next);
      boolean valid =
          switch (kind) {
            case CONDITION -> next.size() == 2;
            case PARALLEL -> next.size() >= 2 && new HashSet<>(next).size() == next.size();
            case END -> next.isEmpty();
            default -> next.size() == 1;
          };
      if (!valid) {
        throw new IllegalArgumentException("Invalid successor count for " + kind);
      }
    }
  }

  private enum Visit {
    ACTIVE,
    DONE
  }

  private final String entry;
  private final Map<String, Step> steps;

  public ProcessGraph(String entry, Map<String, Step> steps) {
    this.entry = Objects.requireNonNull(entry, "entry");
    this.steps = Map.copyOf(steps);
    var visits = new HashMap<String, Visit>();
    visit(entry, visits);
    if (visits.size() != steps.size()) {
      throw new IllegalArgumentException("Process contains unreachable steps");
    }
  }

  private void visit(String id, Map<String, Visit> visits) {
    var previous = visits.putIfAbsent(id, Visit.ACTIVE);
    if (previous == Visit.ACTIVE) {
      throw new IllegalArgumentException("Process contains a cycle");
    }
    if (previous == Visit.DONE) {
      return;
    }
    for (String next : step(id).next()) {
      visit(next, visits);
    }
    visits.put(id, Visit.DONE);
  }

  public ProcessProgress start() {
    return new ProcessProgress(this, List.of(entry), List.of());
  }

  /** Restores progress against the same version of the process definition. */
  public ProcessProgress restore(List<ProcessProgress.Completion> checkpoint) {
    var progress = start();
    for (var completion : checkpoint) {
      progress = progress.complete(completion.step(), completion.conditionResult());
    }
    return progress;
  }

  Kind kind(String id) {
    return step(id).kind();
  }

  boolean precedes(String from, String target) {
    var pending = new ArrayDeque<>(step(from).next());
    var visited = new HashSet<String>();
    while (!pending.isEmpty()) {
      String next = pending.removeFirst();
      if (next.equals(target)) {
        return true;
      }
      if (visited.add(next)) {
        pending.addAll(step(next).next());
      }
    }
    return false;
  }

  public List<String> successors(String completed, Boolean conditionResult) {
    var step = step(completed);
    if ((step.kind() == Kind.CONDITION) != (conditionResult != null)) {
      throw new IllegalArgumentException("A condition result is required only for condition steps");
    }
    return conditionResult == null
        ? step.next()
        : List.of(step.next().get(conditionResult ? 0 : 1));
  }

  public List<String> compensations(List<String> completed) {
    var plan = new ArrayList<String>();
    var seen = new HashSet<String>();
    for (String id : completed.reversed()) {
      if (!seen.add(id)) {
        throw new IllegalArgumentException("A completion can appear only once");
      }
      String action = step(id).compensation();
      if (action != null) {
        plan.add(action);
      }
    }
    return List.copyOf(plan);
  }

  private Step step(String id) {
    var step = steps.get(id);
    if (step == null) {
      throw new IllegalArgumentException("Unknown process step");
    }
    return step;
  }
}
