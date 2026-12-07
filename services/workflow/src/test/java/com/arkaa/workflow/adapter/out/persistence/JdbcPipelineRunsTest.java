package com.arkaa.workflow.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.platform.persistence.ServiceMigrations;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import com.arkaa.workflow.application.PipelineRunStore.Status;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcPipelineRunsTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final Scope OWNER =
      new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private static final Scope OTHER =
      new Scope(UUID.randomUUID(), OWNER.facilityId(), OWNER.actorId());
  private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

  @Test
  void checkpoints_resumeAcrossStoresAndRejectForeignScopeOrExpiredLease() throws Exception {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "workflow_service");
    var admin = JdbcClient.create(source);
    admin.sql("create role workflow_runtime_fixture").update();
    admin.sql("grant usage on schema workflow_service to workflow_runtime_fixture").update();
    admin
        .sql(
            "grant select, insert, update on all tables in schema workflow_service to workflow_runtime_fixture")
        .update();
    UUID definition = UUID.randomUUID();
    admin
        .sql(
            """
            INSERT INTO workflow_service.workflow_definition
                (id, tenant_id, def_code, published_version, created_by, updated_by)
            VALUES (?, ?, 'example', 1, ?, ?)
            """)
        .params(definition, OWNER.tenantId(), OWNER.actorId(), OWNER.actorId())
        .update();
    admin
        .sql(
            """
            INSERT INTO workflow_service.workflow_version
                (id, tenant_id, definition_id, version_no, definition_doc, upload_key, created_by, updated_by)
            VALUES (?, ?, ?, 1, '{"schemaVersion":1,"code":"example","steps":[{"kind":"source","connector":"fixture"},{"kind":"write","connector":"fixture"}]}', 'fixture-upload', ?, ?)
            """)
        .params(UUID.randomUUID(), OWNER.tenantId(), definition, OWNER.actorId(), OWNER.actorId())
        .update();
    byte[] key = new byte[32];
    try (var connection = source.getConnection();
        var bound = new SingleConnectionDataSource(connection, true)) {
      connection.setAutoCommit(false);
      JdbcClient sql = JdbcClient.create(bound);
      var store = new JdbcPipelineRuns(sql, new EncryptedRunCheckpoint(key));
      bind(sql, OWNER);
      UUID request = UUID.randomUUID();
      UUID run = store.start(OWNER, "example", 1, request).orElseThrow().id();
      assertEquals(run, store.start(OWNER, "example", 1, request).orElseThrow().id());
      assertTrue(store.start(OWNER, "example", 2, UUID.randomUUID()).isEmpty());
      var first = store.claim(OWNER, run, NOW, NOW.plusSeconds(30)).orElseThrow();
      assertTrue(store.claim(OWNER, run, NOW.plusSeconds(1), NOW.plusSeconds(31)).isEmpty());
      assertTrue(store.save(first, List.of(Map.of("marker", "sample")), null, false));
      connection.commit();

      bind(sql, OTHER);
      assertTrue(store.find(OTHER, run).isEmpty());
      assertTrue(store.start(OTHER, "example", 1, request).isEmpty());
      assertTrue(store.claim(OTHER, run, NOW, NOW.plusSeconds(30)).isEmpty());
      bind(sql, OWNER);
      var resumed = new JdbcPipelineRuns(sql, new EncryptedRunCheckpoint(key));
      var oldLease = resumed.claim(OWNER, run, NOW, NOW.plusSeconds(30)).orElseThrow();
      assertEquals(1, oldLease.step());
      assertEquals(List.of(Map.of("marker", "sample")), oldLease.rows());
      var newLease =
          resumed.claim(OWNER, run, NOW.plusSeconds(30), NOW.plusSeconds(60)).orElseThrow();
      assertNotEquals(oldLease.leaseId(), newLease.leaseId());
      assertFalse(store.save(oldLease, List.of(), null, true));
      resumed.fail(newLease, "step-failed");
      assertEquals(Status.FAILED, resumed.find(OWNER, run).orElseThrow().status());

      var retry = resumed.claim(OWNER, run, NOW.plusSeconds(31), NOW.plusSeconds(61)).orElseThrow();
      assertEquals(1, retry.step());
      assertTrue(resumed.save(retry, List.of(), null, true));
      assertEquals(Status.COMPLETED, resumed.find(OWNER, run).orElseThrow().status());
      assertEquals(
          2,
          sql.sql("select count(*) from workflow_service.pipeline_run_step")
              .query(Integer.class)
              .single());
      connection.rollback();
    }
  }

  private static void bind(JdbcClient sql, Scope scope) {
    sql.sql("set local role workflow_runtime_fixture").update();
    sql.sql("select set_config('app.tenant_id', ?, true)")
        .param(scope.tenantId().toString())
        .query(String.class)
        .single();
  }
}
