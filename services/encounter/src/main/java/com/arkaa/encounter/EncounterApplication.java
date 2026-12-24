package com.arkaa.encounter;

import com.arkaa.audit.adapter.capture.AuditCapture;
import com.arkaa.audit.adapter.capture.AuditCaptureConfiguration;
import com.arkaa.audit.application.AuditEventSink;
import com.arkaa.encounter.adapter.out.audit.CapturedAccessAudit;
import com.arkaa.encounter.adapter.out.audit.OutboxAuditSink;
import com.arkaa.encounter.adapter.out.persistence.EncounterStore;
import com.arkaa.encounter.application.AccessAudit;
import com.arkaa.encounter.application.EncounterRepository;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.events.EventingConfiguration;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootApplication
@Import({
  PersistenceConfiguration.class,
  ResourceServerConfiguration.class,
  EventingConfiguration.class,
  AuditCaptureConfiguration.class
})
public class EncounterApplication {
  public static void main(String[] args) {
    SpringApplication.run(EncounterApplication.class, args);
  }

  @Bean
  Clock encounterClock() {
    return Clock.systemUTC();
  }

  @Bean
  AuditEventSink encounterAuditSink(EventPublisher events) {
    return new OutboxAuditSink(events);
  }

  @Bean
  AccessAudit encounterAccessAudit(AuditCapture capture) {
    return new CapturedAccessAudit(capture);
  }

  @Bean
  EncounterRepository encounterRepository(JdbcClient jdbc) {
    return new EncounterStore(jdbc);
  }
}
