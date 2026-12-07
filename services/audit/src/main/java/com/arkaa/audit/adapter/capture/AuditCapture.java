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
    var context = PersistenceContext.require();
    sink.publish(
        new AuditEvent(
            ids.generate(),
            context.tenant().tenantId(),
            context.actorId(),
            clock.instant(),
            subject.auditModule(),
            subject.auditEntityType(),
            subject.auditEntityId(),
            action,
            mask(before),
            mask(after),
            reason,
            subject.auditDetails()));
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void recordFailedRead(AuditSubject subject, String reason) {
    record("VIEW", subject, Map.of(), Map.of(), reason);
  }

  private static Map<String, String> mask(Map<String, String> fields) {
    var masked = new HashMap<String, String>();
    fields.forEach((field, value) -> {
      var normalized = field.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
      masked.put(
          field,
          normalized.equals("pan") || SENSITIVE.matcher(normalized).find() ? "changed" : value);
    });
    return masked;
  }
}
