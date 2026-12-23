package com.arkaa.workflow.adapter.out.connector;

import com.arkaa.workflow.application.PipelineConnectors.Operation;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import com.arkaa.workflow.application.TenantFileExport;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

public final class TenantFileExportAdapter implements TenantFileExport {
  private static final JsonMapper JSON = new JsonMapper();
  private final String connector;
  private final FileService fileService;

  public TenantFileExportAdapter(String connector, FileService fileService) {
    this.connector = Objects.requireNonNull(connector, "connector");
    this.fileService = Objects.requireNonNull(fileService, "fileService");
  }

  @Override
  public UUID store(Operation operation, List<Map<String, Object>> rows) {
    if (!connector.equals(operation.connector())) {
      throw new IllegalArgumentException("Export requires the registered tenant file connector");
    }
    return fileService.store(
        new Request(
            operation.scope(),
            operation.runId(),
            operation.step(),
            operation.requestKey(),
            JSON.writeValueAsString(rows)));
  }

  public record Request(Scope scope, UUID run, int step, String requestKey, String payload) {
    @Override
    public String toString() {
      return "File export request";
    }
  }

  @FunctionalInterface
  public interface FileService {
    /** Verify the signed scope, audit the original actor and deduplicate by request key. */
    UUID store(Request request);
  }
}
