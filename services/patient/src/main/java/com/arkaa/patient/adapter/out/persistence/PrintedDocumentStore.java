package com.arkaa.patient.adapter.out.persistence;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.RegistrationDocuments;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Issue;
import com.arkaa.patient.domain.RegistrationDocumentFields.Patient;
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
        .query(
            (r, n) ->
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
              document_type,document_id,reprint_no,reason_code,reason_text,created_by,updated_by)
            VALUES(:id,:tenant,:facility,:patient,:type,:document,:reprint,:reason,:text,:actor,:actor)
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
}
