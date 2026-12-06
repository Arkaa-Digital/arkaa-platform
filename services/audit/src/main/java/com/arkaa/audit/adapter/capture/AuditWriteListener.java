package com.arkaa.audit.adapter.capture;

import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;
import java.util.Map;

/** Register on entities implementing AuditSubject using EntityListeners. */
public class AuditWriteListener {
  private final AuditCapture capture;

  public AuditWriteListener(AuditCapture capture) {
    this.capture = capture;
  }

  @PostPersist
  public void created(Object entity) {
    var subject = (AuditSubject) entity;
    capture.record("CREATE", subject, Map.of(), subject.auditFields(), null);
  }

  @PostUpdate
  public void updated(Object entity) {
    var subject = (AuditSubject) entity;
    capture.record("UPDATE", subject, subject.auditPreviousFields(), subject.auditFields(), null);
  }

  @PostRemove
  public void removed(Object entity) {
    var subject = (AuditSubject) entity;
    capture.record("DELETE", subject, subject.auditFields(), Map.of(), null);
  }
}
