package com.arkaa.audit.adapter.persistence;

import com.arkaa.audit.adapter.capture.AuditCapture;
import com.arkaa.audit.adapter.capture.AuditSubject;
import com.arkaa.audit.adapter.capture.AuditWriteListener;
import com.arkaa.audit.application.AuditEvent;
import com.arkaa.platform.persistence.PersistenceContext;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Consume a locked batch in the same transaction as the central append. */
public class AuditRelay {
  private static final Set<String> PRODUCERS =
      Set.of(
          "organisation_service",
          "patient_service",
          "auth_service",
          "workflow_service",
          "configuration_service",
          "practitioner_service");
  private final JdbcOperations jdbc;
  private final AuditWriteListener listener;
  private final JsonMapper json = new JsonMapper();

  private record Change(
      String auditModule,
      String auditEntityType,
      UUID auditEntityId,
      AuditEvent.Details auditDetails,
      Map<String, String> auditPreviousFields,
      Map<String, String> auditFields,
      Set<String> maskedFields,
      String source)
      implements AuditSubject {
    Change {
      auditPreviousFields = Map.copyOf(auditPreviousFields);
      auditFields = Map.copyOf(auditFields);
      maskedFields = Set.copyOf(maskedFields);
    }
  }

  public AuditRelay(JdbcOperations jdbc, AuditLog log) {
    this.jdbc = jdbc;
    listener =
        new AuditWriteListener(new AuditCapture(event -> log.append(event), Clock.systemUTC()));
  }

  @Transactional
  public void drain(String schema) {
    if (!PRODUCERS.contains(schema)) throw new IllegalArgumentException("Unknown audit producer");
    var tenant = PersistenceContext.require().tenant().tenantId();
    var table = schema + ".audit_pending";
    var query =
        "select * from "
            + table
            + " where tenant_id=? order by created_at,id limit 100 for update skip locked";
    var fields = new TypeReference<Map<String, String>>() {};
    jdbc.query(
        query,
        r -> {
          var id = r.getObject("id", UUID.class);
          var entity = r.getObject("entity_id", UUID.class);
          var type = r.getString("entity_type");
          var details =
              new AuditEvent.Details(
                  "SYSTEM".equals(r.getString("source"))
                      ? AuditEvent.ActorType.SYSTEM
                      : AuditEvent.ActorType.USER,
                  r.getObject("facility_id", UUID.class),
                  type.equals("PATIENT") ? entity : null,
                  null,
                  null,
                  null);
          var change =
              new Change(
                  r.getString("module_code"),
                  type,
                  entity,
                  details,
                  json.readValue(r.getString("before_fields"), fields),
                  json.readValue(r.getString("after_fields"), fields),
                  Set.of((String[]) r.getArray("masked_fields").getArray()),
                  r.getString("source"));
          listener.deliver(
              change,
              r.getString("action"),
              r.getString("reason"),
              id,
              r.getObject("created_by", UUID.class),
              r.getTimestamp("created_at").toInstant());
          jdbc.update("delete from " + table + " where tenant_id=? and id=?", tenant, id);
        },
        tenant);
  }
}
