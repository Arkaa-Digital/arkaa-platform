package com.arkaa.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.document.adapter.DocumentStore;
import com.arkaa.document.adapter.PdfRenderer;
import com.arkaa.document.application.DocumentService;
import com.arkaa.document.application.DocumentService.IdempotencyKeyReused;
import com.arkaa.document.application.DocumentService.PdfStorage;
import com.arkaa.document.application.DocumentService.Snapshot;
import com.arkaa.document.application.DocumentService.StoredPdf;
import com.arkaa.document.application.DocumentService.Template;
import com.arkaa.document.application.DocumentService.TemplateNotFound;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.net.URI;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class DocumentStoreTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void recordsTemplateVersionAndVerifiesWithoutTenantOrClinicalData() throws Exception {
    var admin =
        new DriverManagerDataSource(
            DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    ServiceMigrations.migrate(admin, "document_service");
    try (var connection = admin.getConnection()) {
      var runtime = new SingleConnectionDataSource(connection, true);
      var sql = JdbcClient.create(runtime);
      sql.sql("create role document_runtime").update();
      sql.sql("grant usage on schema document_service to document_runtime").update();
      sql.sql("grant select, insert on all tables in schema document_service to document_runtime")
          .update();
      sql.sql(
              "grant execute on function document_service.verify_document(text) to document_runtime")
          .update();
      sql.sql("set role document_runtime").update();

      var tenant = new TenantContext(UUID.randomUUID());
      var actor = UUID.randomUUID();
      var facility = UUID.randomUUID();
      var origin = URI.create("https://example.test");
      var file = new StoredPdf(UUID.randomUUID(), origin.resolve("/sample.pdf"));
      var printed = new HashMap<String, String>();
      var renders = new int[1];
      var key = UUID.randomUUID();
      var relinked = origin.resolve("/sample-again.pdf");
      var service =
          new DocumentService(
              new DocumentStore(sql),
              (template, fields, url) -> {
                renders[0]++;
                printed.putAll(fields);
                return new PdfRenderer().render(template, fields, url);
              },
              new PdfStorage() {
                @Override
                public StoredPdf store(UUID id, byte[] pdf) {
                  assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                  return file;
                }

                @Override
                public URI link(UUID id) {
                  return relinked;
                }
              },
              origin,
              Clock.systemUTC(),
              new TransactionTemplate(new JdbcTransactionManager(runtime)));
      sql.sql("select set_config('app.tenant_id', ?, false)")
          .param(tenant.tenantId().toString())
          .query(String.class)
          .single();
      var card =
          new Snapshot(
              "REGISTRATION",
              UUID.randomUUID(),
              null,
              "CARD-001",
              "Sample Hospital",
              Map.of("name", "Sample Patient"));
      var generated =
          PersistenceContext.call(
              tenant,
              actor,
              () -> {
                service.publish(
                    new Template("CARD", "PAT", null, "en", "A5", "<p>{{name}}</p>", "", 1));
                service.publish(
                    new Template("CARD", "PAT", null, "en", "A5", "<h1>{{name}}</h1>", "", 2));
                return service.generate(key, "CARD", "en", facility, card);
              });
      assertEquals(file.downloadUrl(), generated.downloadUrl());
      assertEquals("Sample Patient", printed.get("name"));
      assertEquals("Sample Hospital", printed.get("hospital"));
      assertEquals("CARD-001", printed.get("documentNumber"));
      assertEquals(3, printed.size());

      var snapshot =
          new Snapshot(
              "REGISTRATION",
              UUID.randomUUID(),
              null,
              "CARD-002",
              "Sample Hospital",
              Map.of("name", "Second Patient"));
      PersistenceContext.call(
          tenant,
          actor,
          () -> service.generate(UUID.randomUUID(), "CARD", "en", facility, snapshot));
      var again =
          PersistenceContext.call(
              tenant,
              actor,
              () -> service.generate(key, "CARD", "en", facility, card));
      assertEquals(generated.id(), again.id());
      assertEquals(generated.code(), again.code());
      assertEquals(relinked, again.downloadUrl());
      assertEquals(2, renders[0]);
      assertThrows(
          IdempotencyKeyReused.class,
          () ->
              PersistenceContext.call(
                  tenant, actor, () -> service.generate(key, "CARD", "en", facility, snapshot)));
      assertEquals(2, renders[0]);
      assertEquals(
          2,
          sql.sql("select count(*) from document_service.generated_document")
              .query(Integer.class)
              .single());
      assertEquals(
          2,
          sql.sql("select template_version from document_service.generated_document where id = ?")
              .param(generated.id())
              .query(Integer.class)
              .single());

      var store = new DocumentStore(sql);
      assertThrows(
          TemplateNotFound.class, () -> store.active("UNKNOWN", "en", facility, tenant.tenantId()));
      var otherTenant = UUID.randomUUID();
      sql.sql("select set_config('app.tenant_id', ?, false)")
          .param(otherTenant.toString())
          .query(String.class)
          .single();
      assertThrows(TemplateNotFound.class, () -> store.active("CARD", "en", facility, otherTenant));
      assertEquals(
          0,
          sql.sql("select count(*) from document_service.generated_document")
              .query(Integer.class)
              .single());

      sql.sql("select set_config('app.tenant_id', '', false)").query(String.class).single();
      assertEquals(
          0,
          sql.sql("select count(*) from document_service.document_template_master")
              .query(Integer.class)
              .single());
      assertEquals(
          0,
          sql.sql("select count(*) from document_service.generated_document")
              .query(Integer.class)
              .single());
      var verification = new DocumentStore(sql).verify(generated.code());
      assertEquals("Valid", verification.status());
      assertEquals("CARD-001", verification.documentNumber());
      assertEquals("Sample Hospital", verification.hospital());
      assertNull(new DocumentStore(sql).verify("abcdefghijklmnopqrst"));
    }
  }
}
