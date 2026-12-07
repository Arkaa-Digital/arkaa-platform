package com.arkaa.audit.adapter.capture;

import com.arkaa.audit.application.AuditEventSink;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

@Configuration(proxyBeanMethods = false)
@EnableAspectJAutoProxy
public class AuditCaptureConfiguration {
  @Bean
  AuditCapture auditCapture(AuditEventSink sink) {
    return new AuditCapture(sink, Clock.systemUTC());
  }

  @Bean
  AuditWriteListener auditWriteListener(AuditCapture capture) {
    return new AuditWriteListener(capture);
  }

  @Bean
  ReadAuditAspect readAuditAspect(AuditCapture capture) {
    return new ReadAuditAspect(capture);
  }
}
