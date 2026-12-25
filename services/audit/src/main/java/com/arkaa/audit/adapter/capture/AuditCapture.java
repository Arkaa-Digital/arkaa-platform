package com.arkaa.audit.adapter.capture;

import com.arkaa.audit.application.AuditEvent;
import com.arkaa.audit.application.AuditEventSink;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import java.time.Clock;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class AuditCapture {
  private static final Pattern SENSITIVE =
      Pattern.compile(
          "aadhaar|aadhar|adhar|uidai|abha|bank|accountnumber|ifsc|iban|routingnumber|password|passcode|otp|pannumber|panno|pancard|permanentaccountnumber|passport|secret|token");

  private final UuidV7 ids = new UuidV7();
  private final AuditEventSink sink;
  private final Clock clock;

  public AuditCapture(AuditEventSink sink, Clock clock) {
    this.sink = sink;
    this.clock = clock;
  }

  public void record(
      String action,
      AuditSubject subject,
      Map<String, String> before,
      Map<String, String> after,
      String reason) {
    record(
        action,
        subject,
        before,
        after,
        reason,
        ids.generate(),
        PersistenceContext.require().actorId(),
        clock.instant());
  }

  void record(
      String action,
      AuditSubject subject,
      Map<String, String> before,
      Map<String, String> after,
      String reason,
      java.util.UUID id,
      java.util.UUID actor,
      java.time.Instant time) {
    var context = PersistenceContext.require();
    var fields = mask(after, subject);
    fields.put("_source", subject.source());
    sink.publish(
        new AuditEvent(
            id,
            context.tenant().tenantId(),
            actor,
            time,
            subject.auditModule(),
            subject.auditEntityType(),
            subject.auditEntityId(),
            action,
            mask(before, subject),
            fields,
            reason,
            subject.auditDetails()));
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void recordFailedRead(AuditSubject subject, String reason) {
    record("VIEW", subject, Map.of(), Map.of(), reason);
  }

  private static Map<String, String> mask(Map<String, String> fields, AuditSubject subject) {
    var masked = new HashMap<String, String>();
    fields.forEach((field, value) -> {
      var normalized = field.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
      masked.put(
          field,
          subject.maskedFields().contains(field)
                  || normalized.equals("pan")
                  || SENSITIVE.matcher(normalized).find()
              ? "changed"
              : value);
    });
    return masked;
  }
}
