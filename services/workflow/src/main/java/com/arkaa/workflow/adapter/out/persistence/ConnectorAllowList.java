package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.workflow.application.PipelineDefinition.ConnectorDirectory;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ConnectorAllowList implements ConnectorDirectory {
  private final JdbcOperations jdbc;

  public ConnectorAllowList(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true)
  public boolean permits(UUID tenant, String connector, String kind) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            """
            SELECT EXISTS (SELECT 1 FROM workflow_service.connector_allowlist
                           WHERE tenant_id = ? AND connector_code = ? AND step_kind = ?
                             AND facility_id IS NULL AND deleted_at IS NULL)
            """,
            Boolean.class,
            tenant,
            connector,
            kind));
  }
}
