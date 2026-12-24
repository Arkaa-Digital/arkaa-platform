package com.arkaa.order;

import com.arkaa.audit.adapter.capture.AuditCapture;
import com.arkaa.audit.adapter.capture.AuditCaptureConfiguration;
import com.arkaa.audit.application.AuditEventSink;
import com.arkaa.order.adapter.out.audit.CapturedAccessAudit;
import com.arkaa.order.adapter.out.audit.OutboxAuditSink;
import com.arkaa.order.adapter.out.persistence.OrderStore;
import com.arkaa.order.application.AccessAudit;
import com.arkaa.order.application.OrderRepository;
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
public class OrderApplication {
  public static void main(String[] args) {
    SpringApplication.run(OrderApplication.class, args);
  }

  @Bean
  Clock orderClock() {
    return Clock.systemUTC();
  }

  @Bean
  AuditEventSink orderAuditSink(EventPublisher events) {
    return new OutboxAuditSink(events);
  }

  @Bean
  AccessAudit orderAccessAudit(AuditCapture capture) {
    return new CapturedAccessAudit(capture);
  }

  @Bean
  OrderRepository orderRepository(JdbcClient jdbc) {
    return new OrderStore(jdbc);
  }
}
