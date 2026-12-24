package com.arkaa.encounter.adapter.out.audit;

import com.arkaa.audit.adapter.capture.AuditCapture;
import com.arkaa.audit.adapter.capture.AuditSubject;
import com.arkaa.audit.application.AuditEvent;
import com.arkaa.encounter.application.AccessAudit;
import java.util.Map;
import java.util.UUID;

/** Sends encounter access and changes to the shared audit capture. */
public final class CapturedAccessAudit implements AccessAudit {
  private final AuditCapture capture;

  public CapturedAccessAudit(AuditCapture capture) {
    this.capture = capture;
  }

  @Override
  public void record(
      String action,
      Subject subject,
      Map<String, String> before,
      Map<String, String> after,
      String reason) {
    capture.record(action, new Audited(subject), before, after, reason);
  }

  private record Audited(Subject subject) implements AuditSubject {
    @Override
    public String auditModule() {
      return "ENC";
    }

    @Override
    public String auditEntityType() {
      return subject.type();
    }

    @Override
    public UUID auditEntityId() {
      return subject.id();
    }

    @Override
    public AuditEvent.Details auditDetails() {
      return new AuditEvent.Details(
          AuditEvent.ActorType.USER,
          subject.facility(),
          subject.patient(),
          null,
          null,
          subject.trace());
    }
  }
}
