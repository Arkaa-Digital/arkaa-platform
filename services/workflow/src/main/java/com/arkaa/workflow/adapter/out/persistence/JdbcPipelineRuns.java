package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.workflow.application.PipelineRunStore;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

public class JdbcPipelineRuns implements PipelineRunStore {
  private static final String RUN_SELECT =
      """
      SELECT r.id, d.def_code, v.version_no, r.status
      FROM workflow_service.pipeline_run r
      JOIN workflow_service.workflow_version v ON (v.tenant_id, v.id) = (r.tenant_id, r.workflow_version_id)
      JOIN workflow_service.workflow_definition d ON (d.tenant_id, d.id) = (v.tenant_id, v.definition_id)
      WHERE r.tenant_id = :tenant AND r.facility_id = :facility AND r.actor_id = :actor AND r.deleted_at IS NULL
      """;

  private final JdbcClient jdbc;
  private final EncryptedRunCheckpoint checkpoints;
  private final UuidV7 ids = new UuidV7();

  JdbcPipelineRuns(JdbcClient jdbc, EncryptedRunCheckpoint checkpoints) {
    this.jdbc = jdbc;
    this.checkpoints = checkpoints;
  }

  public record Run(UUID id, String pipelineCode, int pipelineVersion, Status status) {}

  public static final class RequestConflict extends RuntimeException {
    public RequestConflict() {
      super("Run request key belongs to a different pipeline version");
    }
  }

  @Transactional
  public Optional<Run> start(Scope scope, String code, int version, UUID request) {
    UUID id = ids.generate();
    var created =
        scoped(
                jdbc.sql(
                    """
                    INSERT INTO workflow_service.pipeline_run
                      (id, tenant_id, facility_id, actor_id, workflow_version_id, request_key, created_by, updated_by)
                    SELECT :id, :tenant, :facility, :actor, v.id, :request, :actor, :actor
                    FROM workflow_service.workflow_definition d
                    JOIN workflow_service.workflow_version v
                      ON (v.tenant_id, v.definition_id, v.version_no) = (d.tenant_id, d.id, d.published_version)
                    WHERE d.tenant_id = :tenant AND d.def_code = :code AND v.version_no = :version
                      AND d.deleted_at IS NULL AND v.deleted_at IS NULL
                      AND (d.facility_id IS NULL OR d.facility_id = :facility)
                      AND (v.facility_id IS NULL OR v.facility_id = :facility)
                    ON CONFLICT (tenant_id, facility_id, actor_id, request_key) DO NOTHING
                    RETURNING id
                    """),
                scope)
            .param("id", id)
            .param("request", request)
            .param("code", code)
            .param("version", version)
            .query(UUID.class)
            .optional();
    if (created.isPresent()) {
      return Optional.of(new Run(id, code, version, Status.PENDING));
    }
    return run(scoped(jdbc.sql(RUN_SELECT + " AND r.request_key = :request"), scope)
            .param("request", request))
        .map(previous -> {
          if (!code.equals(previous.pipelineCode()) || version != previous.pipelineVersion()) {
            throw new RequestConflict();
          }
          return previous;
        });
  }

  @Transactional(readOnly = true)
  public Optional<Run> find(Scope scope, UUID runId) {
    return run(scoped(jdbc.sql(RUN_SELECT + " AND r.id = :id"), scope).param("id", runId));
  }

  @Override
  @Transactional
  public Optional<Claim> claim(Scope scope, UUID runId, Instant now, Instant expires) {
    UUID lease = UUID.randomUUID();
    return scoped(
            jdbc.sql(
                """
                UPDATE workflow_service.pipeline_run r
                SET status = 'RUNNING', lease_id = :lease, lease_expires_at = :expires,
                    updated_by = :actor, updated_at = now(), version = r.version + 1
                FROM workflow_service.workflow_version v
                WHERE (r.tenant_id, r.workflow_version_id) = (v.tenant_id, v.id)
                  AND r.tenant_id = :tenant AND r.facility_id = :facility AND r.actor_id = :actor
                  AND r.id = :id AND r.deleted_at IS NULL
                  AND (r.status IN ('PENDING', 'FAILED') OR (r.status = 'RUNNING' AND r.lease_expires_at <= :now))
                RETURNING r.next_step, v.definition_doc::text, r.checkpoint_bytes
                """),
            scope)
        .param("id", runId)
        .param("lease", lease)
        .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
        .param("expires", OffsetDateTime.ofInstant(expires, ZoneOffset.UTC))
        .query((row, ignored) -> {
          int step = row.getInt(1);
          return new Claim(
              scope,
              runId,
              lease,
              step,
              row.getString(2),
              checkpoints.decode(scope, runId, step, row.getBytes(3)));
        })
        .optional();
  }

  @Override
  @Transactional
  public boolean save(Claim claim, List<Map<String, Object>> rows, UUID fileId, boolean last) {
    int nextStep = claim.step() + 1;
    byte[] snapshot =
        last ? null : checkpoints.encode(claim.scope(), claim.runId(), nextStep, rows);
    if (!release(claim, last ? Status.COMPLETED : Status.PENDING, nextStep, snapshot)) {
      return false;
    }
    step(claim, Status.COMPLETED, null, fileId);
    return true;
  }

  @Override
  @Transactional
  public void fail(Claim claim, String code) {
    if (release(claim, Status.FAILED, claim.step(), null)) {
      step(claim, Status.FAILED, code, null);
    }
  }

  private boolean release(Claim claim, Status status, int next, byte[] snapshot) {
    return scoped(
                jdbc.sql(
                    """
                    UPDATE workflow_service.pipeline_run
                    SET status = :status, lease_id = NULL, lease_expires_at = NULL, next_step = :next,
                        checkpoint_bytes = CASE WHEN :status = 'FAILED' THEN checkpoint_bytes ELSE :snapshot END,
                        updated_by = :actor, updated_at = now(), version = version + 1
                    WHERE tenant_id = :tenant AND facility_id = :facility AND actor_id = :actor
                      AND id = :id AND status = 'RUNNING' AND lease_id = :lease AND next_step = :step
                      AND deleted_at IS NULL
                    """),
                claim.scope())
            .param("id", claim.runId())
            .param("lease", claim.leaseId())
            .param("step", claim.step())
            .param("status", status.name())
            .param("next", next)
            .param("snapshot", snapshot)
            .update()
        == 1;
  }

  private void step(Claim claim, Status status, String failure, UUID fileId) {
    scoped(
            jdbc.sql(
                """
                INSERT INTO workflow_service.pipeline_run_step
                  (id, tenant_id, facility_id, run_id, ordinal, status, failure_code, file_id, created_by, updated_by)
                VALUES (:id, :tenant, :facility, :run, :step, :status, :failure, :file, :actor, :actor)
                ON CONFLICT (tenant_id, run_id, ordinal) DO UPDATE SET
                  status = excluded.status, failure_code = excluded.failure_code, file_id = excluded.file_id,
                  updated_at = now(), updated_by = excluded.updated_by, version = pipeline_run_step.version + 1
                """),
            claim.scope())
        .param("id", ids.generate())
        .param("run", claim.runId())
        .param("step", claim.step())
        .param("status", status.name())
        .param("failure", failure)
        .param("file", fileId)
        .update();
  }

  private static JdbcClient.StatementSpec scoped(JdbcClient.StatementSpec statement, Scope scope) {
    return statement
        .param("tenant", scope.tenantId())
        .param("facility", scope.facilityId())
        .param("actor", scope.actorId());
  }

  private static Optional<Run> run(JdbcClient.StatementSpec statement) {
    return statement
        .query((row, ignored) ->
            new Run(
                row.getObject(1, UUID.class),
                row.getString(2),
                row.getInt(3),
                Status.valueOf(row.getString(4))))
        .optional();
  }
}
