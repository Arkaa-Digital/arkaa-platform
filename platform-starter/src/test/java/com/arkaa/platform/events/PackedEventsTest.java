package com.arkaa.platform.events;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.PostgresTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

class PackedEventsTest extends PostgresTestBase {
  @Test
  void registersAndCompletesOnlyCommittedPublications() {
    EventDatabase.migrate(
        POSTGRES.getJdbcUrl(),
        POSTGRES.getUsername(),
        POSTGRES.getPassword(),
        "packedtest_service");
    try (var app =
        new SpringApplicationBuilder(PackedApp.class)
            .web(WebApplicationType.NONE)
            .properties(
                "spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "spring.datasource.username=" + EventDatabase.ROLE,
                "spring.datasource.password=" + EventDatabase.PASSWORD,
                "arkaa.events.schema=packedtest_service",
                "spring.modulith.events.jdbc.schema=packedtest_service",
                "spring.modulith.events.jdbc.schema-initialization.enabled=false")
            .run()) {
      var tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
      var publisher = app.getBean(EventPublisher.class);
      var sql = app.getBean(JdbcTemplate.class);
      var tenant = UUID.randomUUID();
      var actor = UUID.randomUUID();
      PersistenceContext.run(
          new TenantContext(tenant),
          actor,
          () -> {
            tx.executeWithoutResult(status -> {
              assertEquals(
                  tenant.toString(),
                  sql.queryForObject(
                      "SELECT current_setting('app.tenant_id', true)", String.class));
              publisher.publish(OutboxTest.event(tenant, actor, "item-a"));
              status.setRollbackOnly();
            });
            tx.executeWithoutResult(
                status -> publisher.publish(OutboxTest.event(tenant, actor, "item-b")));
          });
      assertEquals("item-b", app.getBean(Listener.class).subject());
      PersistenceContext.run(
          new TenantContext(tenant),
          actor,
          () ->
              tx.executeWithoutResult(status ->
                  assertEquals(
                      1,
                      sql.queryForObject(
                          "SELECT count(*) FROM packedtest_service.event_publication WHERE completion_date IS NOT NULL",
                          Integer.class))));
      PersistenceContext.run(
          new TenantContext(UUID.randomUUID()),
          actor,
          () ->
              tx.executeWithoutResult(status ->
                  assertEquals(
                      0,
                      sql.queryForObject(
                          "SELECT count(*) FROM packedtest_service.event_publication",
                          Integer.class))));
    }
  }

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @Import({PersistenceConfiguration.class, EventingConfiguration.class})
  static class PackedApp {
    @Bean
    Listener listener() {
      return new Listener();
    }
  }

  static class Listener {
    private String subject;

    @TransactionalEventListener
    public void handle(EventEnvelope event) {
      subject = event.subject();
    }

    public String subject() {
      return subject;
    }
  }
}
