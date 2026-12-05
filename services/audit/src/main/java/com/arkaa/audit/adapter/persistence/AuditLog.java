package com.arkaa.audit.adapter.persistence;

import com.arkaa.audit.application.AuditEvent;
import com.arkaa.platform.persistence.PersistenceContext;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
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
    if (!PersistenceContext.require().tenant().tenantId().equals(event.tenantId())) {
      throw new IllegalArgumentException("Audit event tenant does not match the transaction");
    }
    jdbc.update(
        """
        insert into auditservice.audit_log
          (id, tenant_id, occurred_at, actor_user_id, actor_type, action, module_code,
           entity_type, entity_id, before_json, after_json, reason)
        values (?, ?, ?, ?, 'USER', ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?)
        """,
        event.id(),
        event.tenantId(),
        Timestamp.from(event.occurredAt()),
        event.actorId(),
        event.action(),
        event.module(),
        event.entityType(),
        event.entityId(),
        json.writeValueAsString(event.before()),
        json.writeValueAsString(event.after()),
        event.reason());
  }

  @Transactional(readOnly = true)
  public List<UUID> brokenRows() {
    return jdbc.query(
        "select id from auditservice.broken_rows(?)",
        (row, index) -> row.getObject(1, UUID.class),
        PersistenceContext.require().tenant().tenantId());
  }
}
