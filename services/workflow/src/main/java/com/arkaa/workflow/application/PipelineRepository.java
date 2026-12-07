package com.arkaa.workflow.application;

import java.util.Optional;

public interface PipelineRepository {
  int upload(String code, String definition, String requestKey);

  Optional<String> find(String code, int number);

  boolean publish(String code, int number);

  final class KeyReuse extends RuntimeException {
    public KeyReuse() {
      super("Upload key was already used for a different definition");
    }
  }
}
