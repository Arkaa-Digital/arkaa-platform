package com.arkaa.audit.adapter.capture;

import java.util.Map;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;

@Aspect
public class ReadAuditAspect {
  private final AuditCapture capture;

  public ReadAuditAspect(AuditCapture capture) {
    this.capture = capture;
  }

  @Around(value = "@annotation(annotation)", argNames = "call,annotation")
  public Object audit(ProceedingJoinPoint call, ReadAudit annotation) throws Throwable {
    if (call.getArgs().length == 0 || !(call.getArgs()[0] instanceof AuditSubject subject)) {
      throw new IllegalStateException("An audited read needs an AuditSubject first argument");
    }
    Throwable failure = null;
    try {
      return call.proceed();
    } catch (Throwable problem) {
      failure = problem;
      throw problem;
    } finally {
      if (failure == null) {
        capture.record("VIEW", subject, Map.of(), Map.of(), annotation.reason());
      } else {
        String outcome = failure instanceof SecurityException ? "denied" : "failed";
        try {
          capture.recordFailedRead(subject, annotation.reason() + " [" + outcome + "]");
        } catch (RuntimeException auditFailure) {
          failure.addSuppressed(auditFailure);
        }
      }
    }
  }
}
