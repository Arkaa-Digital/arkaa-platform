package com.arkaa.patient.adapter.out.persistence;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.RegistrationDocuments;
import com.arkaa.patient.application.RegistrationDocuments.Printed;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Issue;
import com.arkaa.patient.domain.RegistrationDocumentFields.Patient;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** PAT-101 printed registration documents; rows are append-only and tenant-isolated. */
public final class PrintedDocumentStore implements RegistrationDocuments.Store {
  private final JdbcClient jdbc;
  private final UuidV7 ids = new UuidV7();

  public PrintedDocumentStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean visible(Context c, UUID patient) {
    Long count =
        jdbc.sql(
                """
                SELECT count(*) FROM patient_service.visible_patient
                WHERE tenant_id=:tenant AND facility_id=:facility AND id=:patient
                """)
            .param("tenant", c.tenant())
            .param("facility", c.facility())
            .param("patient", patient)
            .query(Long.class)
            .single();
    return count > 0;
  }

  @Override
  public boolean active(Context c, UUID patient) {
    Long count =
        jdbc.sql(
                """
                SELECT count(*) FROM patient_service.visible_patient
                WHERE tenant_id=:tenant AND facility_id=:facility AND id=:patient
                  AND status='ACTIVE'
                """)
            .param("tenant", c.tenant())
            .param("facility", c.facility())
            .param("patient", patient)
            .query(Long.class)
            .single();
    return count > 0;
  }

  /**
   * The printable view of an active patient the caller may see, with identifiers masked by the
   * database; empty otherwise.
   */
  public Optional<Patient> printable(Context c, UUID patient) {
    return jdbc.sql(
            """
            SELECT uhid,full_name,years,age_estimated,gender,masked_mobile,aadhaar_masked,abha_masked
            FROM patient_service.printable_patient
            WHERE tenant_id=:tenant AND facility_id=:facility AND id=:patient
            """)
        .param("tenant", c.tenant())
        .param("facility", c.facility())
        .param("patient", patient)
        .query((r, n) ->
            new Patient(
                r.getString("uhid"),
                r.getString("full_name"),
                r.getObject("years", Integer.class),
                r.getBoolean("age_estimated"),
                r.getString("gender"),
                r.getString("masked_mobile"),
                r.getString("aadhaar_masked"),
                r.getString("abha_masked")))
        .optional();
  }

  @Override
  public void lock(Context c, UUID patient, String type) {
    jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
        .param("key", "patient_printed_document:" + c.tenant() + ":" + patient + ":" + type)
        .query()
        .singleRow();
  }

  @Override
  public OptionalInt lastReprint(Context c, UUID patient, String type) {
    Integer last =
        jdbc.sql(
                """
                SELECT max(reprint_no) FROM patient_service.patient_printed_document
                WHERE tenant_id=:tenant AND patient_id=:patient AND document_type=:type
                  AND deleted_at IS NULL
                """)
            .param("tenant", c.tenant())
            .param("patient", patient)
            .param("type", type)
            .query(Integer.class)
            .optional()
            .orElse(null);
    return last == null ? OptionalInt.empty() : OptionalInt.of(last);
  }

  @Override
  public void record(Context c, UUID patient, String type, UUID document, Issue issue) {
    jdbc.sql(
            """
            INSERT INTO patient_service.patient_printed_document(id,tenant_id,facility_id,patient_id,
              document_type,document_id,reprint_no,reason_code,reason_text,request_id,created_by,
              updated_by)
            VALUES(:id,:tenant,:facility,:patient,:type,:document,:reprint,:reason,:text,:key,:actor,
              :actor)
            """)
        .param("id", ids.generate())
        .param("tenant", c.tenant())
        .param("facility", c.facility())
        .param("patient", patient)
        .param("type", type)
        .param("document", document)
        .param("reprint", issue.reprintNo())
        .param("reason", issue.reason() == null ? null : issue.reason().name())
        .param("text", issue.reasonText())
        .param("key", c.key())
        .param("actor", c.actor())
        .update();
  }

  @Override
  public void audit(Context c, UUID patient, String type, Issue issue) {
    jdbc.sql(
            """
            INSERT INTO patient_service.patient_access(id,tenant_id,facility_id,request_id,operation,
              patient_ids,created_by,updated_by)
            VALUES(:id,:tenant,:facility,:key,:operation,CAST(:patients AS uuid[]),:actor,:actor)
            """)
        .param("id", ids.generate())
        .param("tenant", c.tenant())
        .param("facility", c.facility())
        .param("key", c.key())
        .param("operation", (issue.reprintNo() == 0 ? "ISSUE_" : "REPRINT_") + type)
        .param("patients", "{" + patient + "}")
        .param("actor", c.actor())
        .update();
  }

  @Override
  public List<Printed> printed(Context c, UUID patient, UUID before, int limit) {
    return jdbc.sql(
            """
            SELECT id,document_id,document_type,reprint_no,reason_code,created_at,created_by
            FROM patient_service.patient_printed_document
            WHERE tenant_id=:tenant AND patient_id=:patient AND deleted_at IS NULL
              AND (CAST(:before AS uuid) IS NULL OR id < CAST(:before AS uuid))
            ORDER BY id DESC
            LIMIT :limit
            """)
        .param("tenant", c.tenant())
        .param("patient", patient)
        .param("before", before)
        .param("limit", limit)
        .query(PrintedDocumentStore::printedRow)
        .list();
  }

  @Override
  public Optional<Printed> issuedWith(Context c) {
    return jdbc.sql(
            """
            SELECT id,document_id,document_type,reprint_no,reason_code,created_at,created_by
            FROM patient_service.patient_printed_document
            WHERE tenant_id=:tenant AND created_by=:actor AND request_id=:key
            """)
        .param("tenant", c.tenant())
        .param("actor", c.actor())
        .param("key", c.key())
        .query(PrintedDocumentStore::printedRow)
        .optional();
  }

  @Override
  public void auditRead(Context c, UUID patient) {
    jdbc.sql(
            """
            INSERT INTO patient_service.patient_access(id,tenant_id,facility_id,request_id,operation,
              patient_ids,created_by,updated_by)
            VALUES(:id,:tenant,:facility,:key,'READ_PRINTED_DOCUMENTS',CAST(:patients AS uuid[]),
              :actor,:actor)
            """)
        .param("id", ids.generate())
        .param("tenant", c.tenant())
        .param("facility", c.facility())
        .param("key", c.key())
        .param("patients", "{" + patient + "}")
        .param("actor", c.actor())
        .update();
  }

  private static Printed printedRow(ResultSet r, int n) throws SQLException {
    return new Printed(
        r.getObject("id", UUID.class),
        r.getObject("document_id", UUID.class),
        r.getString("document_type"),
        r.getInt("reprint_no"),
        r.getString("reason_code"),
        r.getObject("created_at", OffsetDateTime.class).toInstant(),
        r.getObject("created_by", UUID.class));
  }
}
