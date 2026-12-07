package com.arkaa.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.arkaa.audit.adapter.capture.AuditCapture;
import com.arkaa.audit.adapter.capture.AuditSubject;
import com.arkaa.audit.adapter.capture.AuditWriteListener;
import com.arkaa.audit.adapter.capture.ReadAudit;
import com.arkaa.audit.adapter.capture.ReadAuditAspect;
import com.arkaa.audit.application.AuditEvent;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

class AuditCaptureTest {
  private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  @Test
  void recordsWritesWithContextAndMasksSensitiveFields() {
    var events = new ArrayList<AuditEvent>();
    var listener = new AuditWriteListener(new AuditCapture(events::add, CLOCK));
    var tenant = new TenantContext(UUID.randomUUID());
    var actor = UUID.randomUUID();
    var entity = UUID.randomUUID();
    PersistenceContext.run(
        tenant,
        actor,
        () ->
            listener.created(
                new AuditSubject() {
                  public String auditModule() {
                    return "PAT";
                  }

                  public String auditEntityType() {
                    return "registration";
                  }

                  public UUID auditEntityId() {
                    return entity;
                  }

                  public Map<String, String> auditFields() {
                    return Map.of(
                        "registrationStatus",
                        "ACTIVE",
                        "AADHAR_NO",
                        "synthetic-sensitive",
                        "ABHA_ID",
                        "synthetic-sensitive",
                        "bank_account",
                        "synthetic-sensitive",
                        "PAN_no",
                        "synthetic-sensitive");
                  }
                }));

    var event = events.getFirst();
    assertEquals(NOW, event.occurredAt());
    assertEquals(actor, event.actorId());
    assertEquals(tenant.tenantId(), event.tenantId());
    assertEquals(entity, event.entityId());
    assertEquals("CREATE", event.action());
    assertEquals("ACTIVE", event.after().get("registrationStatus"));
    assertEquals("changed", event.after().get("AADHAR_NO"));
    assertFalse(event.toString().contains("synthetic-sensitive"));
  }

  @Test
  void recordsAnnotatedReadsThroughTheProxy() {
    var events = new ArrayList<AuditEvent>();
    var factory = new AspectJProxyFactory(new RegistrationReader());
    factory.addAspect(new ReadAuditAspect(new AuditCapture(events::add, CLOCK)));
    RegistrationReader reader = factory.getProxy();
    var subject = new Registration(UUID.randomUUID());
    PersistenceContext.run(
        new TenantContext(UUID.randomUUID()),
        UUID.randomUUID(),
        () -> assertEquals(subject.auditEntityId(), reader.read(subject)));
    assertEquals("VIEW", events.getFirst().action());
    assertEquals("Clinical review", events.getFirst().reason());
  }

  @Test
  void recordsDeniedReadsAndPropagatesTheOriginalFailure() {
    var events = new ArrayList<AuditEvent>();
    var factory = new AspectJProxyFactory(new RegistrationReader());
    factory.addAspect(new ReadAuditAspect(new AuditCapture(events::add, CLOCK)));
    RegistrationReader reader = factory.getProxy();
    var subject = new Registration(UUID.randomUUID());
    PersistenceContext.run(
        new TenantContext(UUID.randomUUID()),
        UUID.randomUUID(),
        () ->
            org.junit.jupiter.api.Assertions.assertThrows(
                SecurityException.class, () -> reader.denied(subject)));
    assertEquals(1, events.size());
    assertEquals("VIEW", events.getFirst().action());
    assertEquals("Clinical review [denied]", events.getFirst().reason());
  }

  static class RegistrationReader {
    @ReadAudit(reason = "Clinical review")
    public UUID denied(AuditSubject subject) {
      throw new SecurityException("Denied");
    }

    @ReadAudit(reason = "Clinical review")
    public UUID read(AuditSubject subject) {
      return subject.auditEntityId();
    }
  }

  record Registration(UUID auditEntityId) implements AuditSubject {
    public String auditModule() {
      return "PAT";
    }

    public String auditEntityType() {
      return "registration";
    }
  }
}
