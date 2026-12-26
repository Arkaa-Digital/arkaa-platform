package com.arkaa.patient.adapter.out.persistence;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.patient.adapter.out.privacy.IdentifierProtector;
import com.arkaa.patient.adapter.out.privacy.IdentifierProtector.Kind;
import com.arkaa.patient.application.Directory;
import com.arkaa.patient.application.ImportRow;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class PatientStore implements Directory {
  private final JdbcClient jdbc;
  private final IdentifierProtector protector;
  private final UuidV7 ids = new UuidV7();

  public PatientStore(JdbcClient jdbc, IdentifierProtector protector) {
    this.jdbc = jdbc;
    this.protector = protector;
  }

  private static final String FIELDS =
      """
      id,uhid,left(primary_mobile,2)||'XXXXXX'||right(primary_mobile,2) AS masked_mobile,full_name,coalesce(extract(year from age(current_date,date_of_birth))::int,age_years) AS years,
      gender,blood_group,status,created_at,is_emergency
      """;

  private static Row read(ResultSet r) throws SQLException {
    return new Row(
        r.getObject("id", UUID.class),
        r.getString("uhid"),
        r.getString("masked_mobile"),
        r.getString("full_name"),
        r.getObject("years", Integer.class),
        r.getString("gender"),
        r.getString("blood_group"),
        r.getString("status"),
        r.getTimestamp("created_at").toInstant(),
        r.getBoolean("is_emergency"));
  }

  private JdbcClient.StatementSpec bind(Context c, String sql) {
    return jdbc.sql(sql).param("tenant", c.tenant()).param("facility", c.facility());
  }

  @Override
  public List<Row> search(Context c, Filter f) {
    String condition =
        switch (f.searchType()) {
          case "ALL" ->
              f.query() == null || f.query().isBlank()
                  ? "true"
                  : "search_text @@ plainto_tsquery('simple',:query)";
          case "MOBILE" -> "primary_mobile=:query";
          case "UHID" -> "uhid=:query";
          case "AADHAAR" -> "aadhaar_blind_index=:query";
          case "PAN" -> "pan_blind_index=:query";
          case "PASSPORT" -> "passport_blind_index=:query";
          default -> throw new IllegalArgumentException();
        };
    Object value =
        switch (f.searchType()) {
          case "PAN", "PASSPORT", "AADHAAR" ->
              Base64.getUrlDecoder()
                  .decode(
                      protector.blindIndex(c.tenant(), Kind.valueOf(f.searchType()), f.query()));
          default -> f.query();
        };
    String sql =
        "SELECT "
            + FIELDS
            + " FROM patient_service.visible_patient WHERE tenant_id=:tenant AND facility_id=:facility AND "
            + condition
            + (f.status() == null ? "" : " AND status=:status")
            + (f.gender() == null ? "" : " AND gender=:gender")
            + (f.emergency() == null ? "" : " AND is_emergency=:emergency")
            + (f.from() == null ? "" : " AND created_at>=:start")
            + (f.to() == null ? "" : " AND created_at<:end")
            + (f.selected().isEmpty() ? "" : " AND id IN (:selected)")
            + (f.cursor() == null ? "" : " AND (created_at,id)<(:time,:id)")
            + " ORDER BY created_at DESC,id DESC LIMIT :size";
    var q = bind(c, sql).param("size", f.limit() + 1);
    if (!condition.equals("true")) q.param("query", value);
    if (f.status() != null) q.param("status", f.status());
    if (f.gender() != null) q.param("gender", f.gender());
    if (f.emergency() != null) q.param("emergency", f.emergency());
    if (f.from() != null) q.param("start", Timestamp.from(f.from()));
    if (f.to() != null) q.param("end", Timestamp.from(f.to()));
    if (!f.selected().isEmpty()) q.param("selected", f.selected());
    if (f.cursor() != null) {
      var cursor = Cursor.parse(f.cursor());
      q.param("time", Timestamp.from(cursor.time())).param("id", cursor.id());
    }
    return q.query((r, i) -> read(r)).list();
  }

  @Override
  public List<Candidate> candidates(Context c, Duplicate d) {
    return bind(
            c,
            "SELECT "
                + FIELDS
                + """
                ,primary_mobile=:mobile AS phone_match,lower(full_name)=lower(:name) AS name_match,date_of_birth=:birth AS dob_match
                FROM patient_service.visible_patient WHERE tenant_id=:tenant AND facility_id=:facility
                AND (primary_mobile=:mobile OR lower(full_name)=lower(:name) OR date_of_birth=:birth)
                ORDER BY (coalesce((primary_mobile=:mobile)::int,0)*30+coalesce((lower(full_name)=lower(:name))::int,0)*30
                +coalesce((date_of_birth=:birth)::int,0)*25) DESC,id LIMIT 100
                """)
        .param("mobile", d.mobile())
        .param("name", d.name())
        .param("birth", d.dateOfBirth())
        .query((r, i) ->
            new Candidate(
                read(r),
                r.getBoolean("phone_match"),
                r.getBoolean("name_match"),
                r.getBoolean("dob_match")))
        .list();
  }

  @Override
  public void audit(Context c, String operation, List<UUID> patients) {
    bind(
            c,
            """
            INSERT INTO patient_service.patient_access(id,tenant_id,facility_id,request_id,operation,patient_ids,created_by,updated_by)
            VALUES(:id,:tenant,:facility,:key,:operation,CAST(:patients AS uuid[]),:actor,:actor)
            """)
        .param("id", ids.generate())
        .param("key", c.key())
        .param("actor", c.actor())
        .param("operation", operation)
        .param(
            "patients",
            "{" + String.join(",", patients.stream().map(UUID::toString).toList()) + "}")
        .update();
  }

  @Override
  public void auditExport(Context c, UUID exportId, List<UUID> patients) {
    bind(
            c,
            """
            INSERT INTO patient_service.patient_access(id,tenant_id,facility_id,request_id,operation,patient_ids,export_id,created_by,updated_by)
            VALUES(:id,:tenant,:facility,:key,'EXPORT',CAST(:patients AS uuid[]),:export,:actor,:actor)
            """)
        .param("id", ids.generate())
        .param("key", c.key())
        .param("actor", c.actor())
        .param("export", exportId)
        .param(
            "patients",
            "{" + String.join(",", patients.stream().map(UUID::toString).toList()) + "}")
        .update();
  }

  private void protect(
      JdbcClient.StatementSpec q, Context c, Kind kind, String value, String prefix) {
    var p = value == null ? null : protector.protect(c.tenant(), kind, value);
    var decoder = Base64.getUrlDecoder();
    // PAT-101 decision Q1: the full Aadhaar number is never stored, only the masked last four
    // digits and the keyed lookup used for the duplicate search.
    if (kind != Kind.AADHAAR) {
      q.param(prefix, p == null ? null : decoder.decode(p.ciphertext()));
    }
    q.param(prefix + "Index", p == null ? null : decoder.decode(p.blindIndex()))
        .param(prefix + "Version", p == null ? null : p.keyVersion())
        .param(prefix + "Mask", p == null ? null : p.masked());
  }

  @Override
  public boolean allocated(Context c, ImportRow row) {
    return bind(
            c,
            """
            SELECT EXISTS(SELECT 1 FROM patient_service.patient_import_allocation
            WHERE tenant_id=:tenant AND facility_id=:facility AND request_id=:key AND uhid=:uhid
            AND pipeline_actor=:actor AND deleted_at IS NULL AND expires_at>current_timestamp)
            """)
        .param("key", c.key())
        .param("uhid", row.uhid())
        .param("actor", c.actor())
        .query(Boolean.class)
        .single();
  }

  @Override
  public void ingest(Context c, ImportRow row) {
    var id = ids.generate();
    var q =
        bind(
                c,
                """
                INSERT INTO patient_service.patient_master(id,tenant_id,facility_id,registered_facility_id,uhid,first_name,gender,primary_mobile,date_of_birth,
                registration_source,status,created_by,updated_by,aadhaar_blind_index,aadhaar_key_version,aadhaar_masked,
                pan_number,pan_blind_index,pan_key_version,pan_masked,passport_number,passport_blind_index,passport_key_version,passport_masked)
                VALUES(:id,:tenant,:facility,:facility,:uhid,:name,:gender,:mobile,:birth,'IMPORT','ACTIVE',:actor,:actor,
                :aIndex,:aVersion,:aMask,:p,:pIndex,:pVersion,:pMask,:s,:sIndex,:sVersion,:sMask)
                """)
            .param("id", id)
            .param("uhid", row.uhid())
            .param("name", row.firstName())
            .param("gender", row.gender())
            .param("mobile", row.mobile())
            .param("birth", row.dateOfBirth())
            .param("actor", c.actor());
    protect(q, c, Kind.AADHAAR, row.aadhaar(), "a");
    protect(q, c, Kind.PAN, row.pan(), "p");
    protect(q, c, Kind.PASSPORT, row.passport(), "s");
    q.update();
    audit(c, "IMPORT", List.of(id));
  }
}
