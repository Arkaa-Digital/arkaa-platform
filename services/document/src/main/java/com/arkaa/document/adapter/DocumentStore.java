package com.arkaa.document.adapter;

import com.arkaa.document.application.DocumentService.Issued;
import com.arkaa.document.application.DocumentService.Published;
import com.arkaa.document.application.DocumentService.Repository;
import com.arkaa.document.application.DocumentService.Snapshot;
import com.arkaa.document.application.DocumentService.Template;
import com.arkaa.document.application.DocumentService.TemplateNotFound;
import com.arkaa.platform.persistence.PersistenceContext;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public record DocumentStore(JdbcClient sql) implements Repository {
  public record Verification(
      String status,
      String documentType,
      String documentNumber,
      String hospital,
      OffsetDateTime issuedAt) {}

  @Override
  public void publish(UUID id, Template t, PersistenceContext context) {
    sql.sql(
            """
            INSERT INTO document_service.document_template_master
            (id, tenant_id, template_code, module_code, facility_id, language, paper_size, html_body, css,
             version_no, is_default, status, created_by, updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, true, 'PUBLISHED', ?, ?)
            """)
        .params(id, context.tenant().tenantId(), t.code(), t.module(), t.facility())
        .params(t.language(), t.paper(), t.html(), t.css(), t.version())
        .params(context.actorId(), context.actorId())
        .update();
  }

  @Override
  public Published active(String code, String language, UUID facility, UUID tenant) {
    return sql.sql(
            """
            SELECT id, template_code AS code, version_no AS version, html_body AS html, css, paper_size AS paper
            FROM document_service.document_template_master
            WHERE tenant_id = ? AND template_code = ? AND language = ?
              AND (facility_id = ? OR facility_id IS NULL) AND status = 'PUBLISHED' AND deleted_at IS NULL
            ORDER BY facility_id NULLS LAST, version_no DESC LIMIT 1
            """)
        .params(tenant, code, language, facility)
        .query(Published.class)
        .optional()
        .orElseThrow(TemplateNotFound::new);
  }

  @Override
  public Optional<Issued> issued(UUID tenant, UUID idempotencyKey) {
    return sql.sql(
            """
            SELECT id, verification_code AS code, document_type, data_hash AS hash
            FROM document_service.generated_document
            WHERE tenant_id = ? AND idempotency_key = ? AND deleted_at IS NULL
            """)
        .params(tenant, idempotencyKey)
        .query(Issued.class)
        .optional();
  }

  @Override
  public void record(
      UUID id,
      UUID idempotencyKey,
      UUID facility,
      Published template,
      Snapshot snapshot,
      UUID file,
      String code,
      String hash,
      PersistenceContext context) {
    sql.sql(
            """
            INSERT INTO document_service.generated_document
            (id, tenant_id, facility_id, template_id, template_version, entity_type, entity_id, patient_id,
             file_id, verification_code, data_hash, document_type, document_number, hospital, idempotency_key,
             created_by, updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """)
        .params(id, context.tenant().tenantId(), facility, template.id(), template.version())
        .params(snapshot.entityType(), snapshot.entityId(), snapshot.patientId(), file, code, hash)
        .params(template.code(), snapshot.number(), snapshot.hospital(), idempotencyKey)
        .params(context.actorId(), context.actorId())
        .update();
  }

  public Verification verify(String code) {
    return sql.sql(
            "SELECT status, document_type, document_number, hospital, issued_at FROM document_service.verify_document(?)")
        .param(code)
        .query(Verification.class)
        .optional()
        .orElse(null);
  }
}
