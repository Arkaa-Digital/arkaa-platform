package com.arkaa.audit.adapter.persistence;

import com.arkaa.audit.application.AuditEvent;
import com.arkaa.audit.application.MissingAuditPartition;
import com.arkaa.platform.persistence.PersistenceContext;
import java.sql.Timestamp;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

public class AuditLog {
  private final JdbcOperations jdbc;
  private final JsonMapper json = JsonMapper.builder().build();

  public AuditLog(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional
  public void append(AuditEvent event) {
    var context = PersistenceContext.require();
    if (!context.tenant().tenantId().equals(event.tenantId())) {
      throw new IllegalArgumentException("Audit event tenant does not match the transaction");
    }
    try {
      jdbc.update(
          """
          insert into audit_service.audit_log
            (id, tenant_id, occurred_at, actor_user_id, actor_type, action, module_code,
             entity_type, entity_id, before_json, after_json, reason, facility_id, patient_id,
             ip_address, user_agent, trace_id, created_by)
          values (?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?, ?,
             cast(? as inet), ?, ?, ?)
          """,
          event.id(),
          event.tenantId(),
          Timestamp.from(event.occurredAt()),
          event.actorId(),
          event.details().actorType().name(),
          event.action(),
          event.module(),
          event.entityType(),
          event.entityId(),
          json.writeValueAsString(event.before()),
          json.writeValueAsString(event.after()),
          event.reason(),
          event.details().facilityId(),
          event.details().patientId(),
          event.details().ipAddress(),
          event.details().userAgent(),
          event.details().traceId(),
          context.actorId());
    } catch (DataIntegrityViolationException failure) {
      if (failure.getMostSpecificCause() instanceof PSQLException sql
          && "23514".equals(sql.getSQLState())) {
        var error = sql.getServerErrorMessage();
        if (error != null
            && "audit_log".equals(error.getTable())
            && "ExecFindPartition".equals(error.getRoutine())) {
          throw new MissingAuditPartition(
              YearMonth.from(event.occurredAt().atOffset(ZoneOffset.UTC)), failure);
        }
      }
      throw failure;
    }
  }

  @Transactional(readOnly = true)
  public List<UUID> brokenRows() {
    return jdbc.query(
        "select id from audit_service.broken_rows(?)",
        (row, index) -> row.getObject(1, UUID.class),
        PersistenceContext.require().tenant().tenantId());
  }
}
