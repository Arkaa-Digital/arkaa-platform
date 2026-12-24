package com.arkaa.workflow.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PipelineRepository {
  int upload(String code, String definition, String requestKey);

  Optional<String> find(String code, int number);

  boolean publish(String code, int number);

  /**
   * Pipelines of the current tenant in code order, after the given code ("" for the first page), at
   * most {@code limit}; deleted definitions are left out.
   */
  List<Summary> list(String after, int limit);

  /** One pipeline in the library: no definition body, sample rows or payload. */
  record Summary(String code, int latestVersion, Integer publishedVersion, Instant updatedAt) {}

  final class KeyReuse extends RuntimeException {
    public KeyReuse() {
      super("Upload key was already used for a different definition");
    }
  }
}
