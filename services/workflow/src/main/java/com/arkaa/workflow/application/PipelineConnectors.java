package com.arkaa.workflow.application;

import com.arkaa.workflow.application.PipelineRunStore.Scope;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Resolves named connectors, authorises each operation, and deduplicates effects by request key.
 */
public interface PipelineConnectors {
  record Operation(Scope scope, UUID runId, int step, String connector) {
    public String requestKey() {
      return scope.tenantId() + ":" + runId + ":" + step;
    }
  }

  List<Map<String, Object>> source(Operation operation);

  List<Map<String, Object>> lookup(Operation operation, List<Map<String, Object>> rows);

  void write(Operation operation, List<Map<String, Object>> rows);
}
