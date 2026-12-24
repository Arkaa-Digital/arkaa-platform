package com.arkaa.encounter.adapter.out.audit;

import com.arkaa.audit.application.AuditEvent;
import com.arkaa.audit.application.AuditEventSink;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.events.EventPublisher;
import java.net.URI;
import java.util.HashMap;

/** Writes access and change audit to the service outbox in the caller's transaction. */
public final class OutboxAuditSink implements AuditEventSink {
  public static final String TYPE = "enc.audit.recorded.v1";
  private final EventPublisher events;

  public OutboxAuditSink(EventPublisher events) {
    this.events = events;
  }

  @Override
  public void publish(AuditEvent event) {
    var details = event.details();
    var data = new HashMap<String, Object>();
    data.put("id", event.id());
    data.put("module", event.module());
    data.put("entityType", event.entityType());
    data.put("entityId", event.entityId());
    data.put("action", event.action());
    data.put("before", event.before());
    data.put("after", event.after());
    data.put("reason", event.reason());
    data.put("actorType", details.actorType().name());
    if (details.patientId() != null) data.put("patientId", details.patientId());
    events.publish(
        new EventEnvelope(
            event.id(),
            URI.create("/encounter"),
            TYPE,
            event.occurredAt(),
            event.tenantId(),
            details.facilityId(),
            event.actorId(),
            details.traceId(),
            event.entityId().toString(),
            data));
  }
}
