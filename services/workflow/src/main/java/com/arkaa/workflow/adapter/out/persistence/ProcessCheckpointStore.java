package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.workflow.adapter.out.persistence.ProcessWaitStore.Scope;
import com.arkaa.workflow.application.ProcessRunWorker;
import com.arkaa.workflow.application.ProcessRunWorker.Checkpoint;
import com.arkaa.workflow.domain.ProcessProgress.Completion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

public class ProcessCheckpointStore implements ProcessRunWorker.Checkpoints {
  private static final JsonMapper JSON = new JsonMapper();
  private static final TypeReference<List<Completion>> COMPLETIONS = new TypeReference<>() {};
  private final NamedParameterJdbcOperations jdbc;

  public ProcessCheckpointStore(NamedParameterJdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<Checkpoint> find(ProcessRunWorker.Run run) {
    var scope = run.scope();
    return find(new Scope(scope.tenant(), scope.facility(), run.actor()), scope.run());
  }

  @Override
  @Transactional
  public boolean save(ProcessRunWorker.Run run, long version, List<Completion> completions) {
    var scope = run.scope();
    return save(
        new Scope(scope.tenant(), scope.facility(), run.actor()),
        scope.run(),
        version,
        completions);
  }

  @Transactional
  public boolean create(Scope scope, UUID run, UUID definitionVersion) {
    return jdbc.update(
            """
            INSERT INTO workflow_service.process_checkpoint
               (id, tenant_id, facility_id, definition_version_id, created_by, updated_by)
            VALUES (:run, :tenant, :facility, :definition, :actor, :actor)
            ON CONFLICT (id) DO NOTHING
            """,
            parameters(scope, run).addValue("definition", definitionVersion))
        == 1;
  }

  @Transactional(readOnly = true)
  public Optional<Checkpoint> find(Scope scope, UUID run) {
    return jdbc
        .query(
            """
            SELECT definition_version_id, version, completions_json
            FROM workflow_service.process_checkpoint
            WHERE id = :run AND tenant_id = :tenant AND facility_id = :facility AND deleted_at IS NULL
            """,
            parameters(scope, run),
            (row, index) ->
                new Checkpoint(
                    row.getObject("definition_version_id", UUID.class),
                    row.getLong("version"),
                    JSON.readValue(row.getString("completions_json"), COMPLETIONS)))
        .stream()
        .findFirst();
  }

  @Transactional
  public boolean save(Scope scope, UUID run, long expectedVersion, List<Completion> completions) {
    return jdbc.update(
            """
            UPDATE workflow_service.process_checkpoint
            SET completions_json = CAST(:progress AS jsonb), updated_by = :actor,
                updated_at = statement_timestamp(), version = version + 1
            WHERE id = :run AND tenant_id = :tenant AND facility_id = :facility
              AND version = :version AND deleted_at IS NULL
            """,
            parameters(scope, run)
                .addValue("progress", JSON.writeValueAsString(List.copyOf(completions)))
                .addValue("version", expectedVersion))
        == 1;
  }

  private static MapSqlParameterSource parameters(Scope scope, UUID run) {
    return new MapSqlParameterSource()
        .addValue("run", run)
        .addValue("tenant", scope.tenant())
        .addValue("facility", scope.facility())
        .addValue("actor", scope.actor());
  }
}
