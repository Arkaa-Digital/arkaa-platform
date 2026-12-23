package com.arkaa.workflow.domain;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** The pending and completed steps in a single process execution. */
public final class ProcessProgress {
  private final ProcessGraph graph;
  private final List<String> pending;

  public record Completion(String step, Boolean conditionResult) {}

  private final List<Completion> completed;

  ProcessProgress(ProcessGraph graph, List<String> pending, List<Completion> completed) {
    this.graph = graph;
    this.pending = List.copyOf(pending);
    this.completed = List.copyOf(completed);
  }

  public List<String> ready() {
    return pending.stream()
        .filter(candidate -> pending.stream().noneMatch(other -> graph.precedes(other, candidate)))
        .toList();
  }

  public ProcessGraph.Kind kind(String step) {
    return graph.kind(step);
  }

  public ProcessProgress complete(String step, Boolean conditionResult) {
    if (!ready().contains(step)) {
      throw new IllegalStateException("Process step is not ready");
    }
    var next = new LinkedHashSet<>(pending);
    next.remove(step);
    next.addAll(graph.successors(step, conditionResult));
    var history = new ArrayList<>(completed);
    history.add(new Completion(step, conditionResult));
    return new ProcessProgress(graph, List.copyOf(next), history);
  }

  public List<Completion> checkpoint() {
    return completed;
  }

  public boolean finished() {
    return pending.isEmpty();
  }

  public List<String> compensations() {
    return graph.compensations(completed.stream().map(Completion::step).toList());
  }
}
