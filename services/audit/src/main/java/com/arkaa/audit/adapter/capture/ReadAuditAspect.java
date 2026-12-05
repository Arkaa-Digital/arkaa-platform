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
    var result = call.proceed();
    capture.record("VIEW", subject, Map.of(), Map.of(), annotation.reason());
    return result;
  }
}
