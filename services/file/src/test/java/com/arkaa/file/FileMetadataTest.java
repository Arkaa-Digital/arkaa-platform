package com.arkaa.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.file.adapter.persistence.JdbcFileMetadata;
import com.arkaa.file.domain.FileMetadata;
import com.arkaa.file.domain.Retention;
import com.arkaa.file.domain.Status;
import com.arkaa.file.domain.Upload;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class FileMetadataTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void storesTenantScopedMetadataAndSettlesOnce() throws Exception {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "file_service");
    var admin = new JdbcTemplate(source);
    assertEquals(
        "pk_file_store",
        admin.queryForObject(
            """
            select conname from pg_constraint
            where conrelid = 'file_service.file_store'::regclass and contype = 'p'
            """,
            String.class));
    assertEquals(
        2,
        admin.queryForObject(
            """
            select count(*) from information_schema.columns
            where table_schema = 'file_service' and table_name = 'file_store'
              and column_name in ('deleted_at', 'deleted_by')
            """,
            Integer.class));
    admin.execute("create role file_runtime");
    admin.execute("grant usage on schema file_service to file_runtime");
    admin.execute("grant select, insert, update on file_service.file_store to file_runtime");

    var tenant = new TenantContext(UUID.randomUUID());
    var actor = UUID.randomUUID();
    var upload =
        new Upload(
            UUID.randomUUID(),
            "patient",
            null,
            null,
            null,
            "example.pdf",
            "application/pdf",
            20,
            Retention.CLINICAL,
            null);
    var clock = Clock.systemUTC();
    var file =
        new FileMetadata(
            UUID.randomUUID(),
            tenant.tenantId(),
            "tenant/example",
            upload,
            actor,
            clock.instant(),
            Status.PENDING,
            null,
            null);
    try (var connection = source.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      jdbc.execute("set local role file_runtime");
      jdbc.queryForObject(
          "select set_config('app.tenant_id', ?, true)",
          String.class,
          tenant.tenantId().toString());
      var store = new JdbcFileMetadata(jdbc, clock);
      store.insert(file);
      assertEquals(upload, store.find(file.id()).orElseThrow().upload());
      var accepted =
          new FileMetadata(
              file.id(),
              file.tenantId(),
              file.key(),
              upload,
              actor,
              file.createdAt(),
              Status.AVAILABLE,
              "available-version",
              "a".repeat(64));
      var rejected =
          new FileMetadata(
              file.id(),
              file.tenantId(),
              file.key(),
              upload,
              actor,
              file.createdAt(),
              Status.QUARANTINED,
              "rejected-version",
              null);
      PersistenceContext.run(
          tenant,
          actor,
          () -> {
            assertEquals(Status.AVAILABLE, store.settle(accepted).status());
            assertEquals("available-version", store.settle(rejected).objectVersion());
          });
      jdbc.queryForObject(
          "select set_config('app.tenant_id', ?, true)",
          String.class,
          UUID.randomUUID().toString());
      assertTrue(store.find(file.id()).isEmpty());
      var foreignInsert =
          new FileMetadata(
              UUID.randomUUID(),
              tenant.tenantId(),
              "another-key",
              upload,
              actor,
              clock.instant(),
              Status.PENDING,
              null,
              null);
      assertThrows(DataAccessException.class, () -> store.insert(foreignInsert));
      connection.rollback();
    }
  }
}
