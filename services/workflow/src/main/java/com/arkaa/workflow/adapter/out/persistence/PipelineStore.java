package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.workflow.application.PipelineRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.stereotype.Repository;

@Repository
public class PipelineStore implements PipelineRepository {
  private final JdbcOperations jdbc;
  private final UuidV7 ids = new UuidV7();

  public PipelineStore(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public int upload(String code, String definition, String requestKey) {
    var scope = PersistenceContext.require();
    var tenant = scope.tenant().tenantId();
    var actor = scope.actorId();
    jdbc.queryForObject(
        "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
        (row, index) -> true,
        "workflow:upload:" + tenant + ":" + requestKey);
    var previous =
        jdbc.query(
            """
            SELECT version_no, definition_doc = ?::jsonb
            FROM workflow_service.workflow_version WHERE tenant_id = ? AND upload_key = ?
            """,
            (row, index) -> new Upload(row.getInt(1), row.getBoolean(2)),
            definition,
            tenant,
            requestKey);
    if (!previous.isEmpty()) {
      var upload = previous.getFirst();
      if (!upload.matches()) throw new KeyReuse();
      return upload.version();
    }
    Integer version =
        jdbc.queryForObject(
            """
            WITH allocated AS (
              INSERT INTO workflow_service.workflow_definition (id, tenant_id, def_code, created_by, updated_by)
              VALUES (?, ?, ?, ?, ?)
              ON CONFLICT (tenant_id, def_code) DO UPDATE SET
                next_version = workflow_definition.next_version + 1, updated_by = excluded.updated_by,
                updated_at = now(), version = workflow_definition.version + 1
              RETURNING id, next_version - 1 AS version_no
            )
            INSERT INTO workflow_service.workflow_version
              (id, tenant_id, definition_id, version_no, definition_doc, upload_key, created_by, updated_by)
            SELECT ?, ?, id, version_no, ?::jsonb, ?, ?, ? FROM allocated
            RETURNING version_no
            """,
            Integer.class,
            ids.generate(),
            tenant,
            code,
            actor,
            actor,
            ids.generate(),
            tenant,
            definition,
            requestKey,
            actor,
            actor);
    return Objects.requireNonNull(version, "Version allocation did not return a number");
  }

  @Override
  public Optional<String> find(String code, int number) {
    return jdbc
        .query(
            """
            SELECT v.definition_doc::text FROM workflow_service.workflow_version v
            JOIN workflow_service.workflow_definition d ON d.id = v.definition_id AND d.tenant_id = v.tenant_id
            WHERE d.tenant_id = ? AND d.def_code = ? AND v.version_no = ?
            """,
            (row, index) -> row.getString(1),
            tenant(),
            code,
            number)
        .stream()
        .findFirst();
  }

  @Override
  public boolean publish(String code, int number) {
    var scope = PersistenceContext.require();
    int changed =
        jdbc.update(
            """
            UPDATE workflow_service.workflow_definition d
            SET published_version = v.version_no, updated_by = ?, updated_at = now(), version = d.version + 1
            FROM workflow_service.workflow_version v
            WHERE d.tenant_id = ? AND d.def_code = ?
              AND v.tenant_id = d.tenant_id AND v.definition_id = d.id AND v.version_no = ?
              AND d.published_version IS DISTINCT FROM v.version_no
            """,
            scope.actorId(),
            scope.tenant().tenantId(),
            code,
            number);
    return changed == 1 || find(code, number).isPresent();
  }

  @Override
  public List<Summary> list(String after, int limit) {
    return jdbc.query(
        """
        SELECT d.def_code, d.next_version - 1, d.published_version, d.updated_at
        FROM workflow_service.workflow_definition d
        WHERE d.tenant_id = ? AND d.deleted_at IS NULL AND d.def_code COLLATE "C" > ?
        ORDER BY d.def_code COLLATE "C"
        LIMIT ?
        """,
        (row, index) ->
            new Summary(
                row.getString(1),
                row.getInt(2),
                row.getObject(3, Integer.class),
                row.getTimestamp(4).toInstant()),
        tenant(),
        after,
        limit);
  }

  private record Upload(int version, boolean matches) {}

  private static UUID tenant() {
    return PersistenceContext.require().tenant().tenantId();
  }
}
