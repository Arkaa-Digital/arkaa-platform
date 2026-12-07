package com.arkaa.workflow.application;

import com.arkaa.workflow.application.PipelineConnectors.Operation;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@FunctionalInterface
public interface TenantFileExport {
  /** Store only in the operation tenant's file service and deduplicate by request key. */
  UUID store(Operation operation, List<Map<String, Object>> rows);
}
