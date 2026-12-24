package com.arkaa.patient.adapter.out.persistence;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.application.Registration;
import com.arkaa.patient.application.Registrations;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class RegistrationStore implements Registrations {
  private final JdbcClient jdbc;
  private final UuidV7 ids = new UuidV7();

  public RegistrationStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  private JdbcClient.StatementSpec bind(Context c, String sql) {
    return jdbc.sql(sql)
        .param("tenant", c.tenant())
        .param("facility", c.facility())
        .param("actor", c.actor());
  }

  @Override
  public Optional<Registered> byRequest(Context c) {
    return bind(
            c,
            """
            SELECT m.id, m.uhid, m.primary_mobile
            FROM patient_service.patient_access a
            JOIN patient_service.patient_master m ON m.tenant_id = a.tenant_id AND m.id = a.patient_ids[1]
            WHERE a.tenant_id = :tenant AND a.facility_id = :facility AND a.created_by = :actor
              AND a.request_id = :key AND a.operation = 'REGISTER'
            """)
        .param("key", c.key())
        .query((r, i) ->
            new Registered(
                r.getObject("id", UUID.class), r.getString("uhid"), r.getString("primary_mobile")))
        .optional();
  }

  @Override
  public Optional<String> nextUhid(Context c) {
    return bind(
            c,
            """
            UPDATE patient_service.patient_uhid_series
            SET next_value = next_value + 1, updated_by = :actor
            WHERE tenant_id = :tenant AND facility_id = :facility AND deleted_at IS NULL
            RETURNING prefix, next_value - 1 AS taken
            """)
        .query((r, i) -> uhid(r.getString("prefix"), r.getLong("taken")))
        .optional();
  }

  private static String uhid(String prefix, long number) {
    return prefix + String.format(Locale.ROOT, "%08d", number);
  }

  @Override
  public UUID register(Context c, Registration input, String uhid) {
    var id = ids.generate();
    bind(
            c,
            """
            INSERT INTO patient_service.patient_master
              (id, tenant_id, facility_id, registered_facility_id, uhid, first_name, last_name, gender,
               primary_mobile, date_of_birth, registration_source, status, created_by, updated_by)
            VALUES (:id, :tenant, :facility, :facility, :uhid, :first, :last, :gender,
                    :mobile, :birth, 'COUNTER', 'ACTIVE', :actor, :actor)
            """)
        .param("id", id)
        .param("uhid", uhid)
        .param("first", input.firstName())
        .param("last", input.lastName())
        .param("gender", input.gender())
        .param("mobile", input.mobile())
        .param("birth", input.dateOfBirth())
        .update();
    return id;
  }

  @Override
  public List<Suspect> suspects(Context c, Registration input, UUID registered) {
    return bind(
            c,
            """
            SELECT id, primary_mobile = :mobile AS mobile_match,
                   lower(concat_ws(' ', first_name, middle_name, last_name)) = lower(:name) AS name_match,
                   coalesce(date_of_birth = :birth, false) AS birth_match
            FROM patient_service.patient_master
            WHERE tenant_id = :tenant AND id <> :id AND deleted_at IS NULL
              AND (primary_mobile = :mobile
                   OR lower(concat_ws(' ', first_name, middle_name, last_name)) = lower(:name))
            ORDER BY (primary_mobile = :mobile)::int
                   + (lower(concat_ws(' ', first_name, middle_name, last_name)) = lower(:name))::int
                   + coalesce((date_of_birth = :birth)::int, 0) DESC, id
            LIMIT 20
            """)
        .param("id", registered)
        .param("mobile", input.mobile())
        .param("name", input.fullName())
        .param("birth", input.dateOfBirth())
        .query((r, i) ->
            new Suspect(
                r.getObject("id", UUID.class),
                r.getBoolean("mobile_match"),
                r.getBoolean("name_match"),
                r.getBoolean("birth_match")))
        .list();
  }

  @Override
  public void recordSuspect(Context c, UUID patient, UUID candidate, int score) {
    bind(
            c,
            """
            INSERT INTO patient_service.patient_duplicate_candidate
              (id, tenant_id, facility_id, patient_id, candidate_patient_id, score, created_by, updated_by)
            VALUES (:id, :tenant, :facility, :patient, :candidate, :score, :actor, :actor)
            """)
        .param("id", ids.generate())
        .param("patient", patient)
        .param("candidate", candidate)
        .param("score", score)
        .update();
  }

  @Override
  public Optional<Details> details(Context c, UUID patient) {
    return bind(
            c,
            """
            SELECT m.id, m.uhid, concat_ws(' ', m.first_name, m.middle_name, m.last_name) AS full_name,
                   m.gender, m.date_of_birth, m.age_years, m.primary_mobile, m.status, m.created_at,
                   m.is_emergency
            FROM patient_service.patient_master m
            WHERE m.tenant_id = :tenant AND m.facility_id = :facility AND m.id = :id
              AND m.deleted_at IS NULL
              AND (EXISTS (SELECT 1 FROM patient_service.visible_patient v
                           WHERE v.tenant_id = m.tenant_id AND v.facility_id = m.facility_id
                             AND v.id = m.id)
                   OR (m.created_by = :actor AND m.registration_source = 'COUNTER'
                       AND m.status IN ('ACTIVE', 'INACTIVE')
                       AND m.disclosure_classification = 'UNKNOWN'
                       AND NOT m.is_vip AND NOT m.is_mlc AND NOT m.is_unknown
                       AND NOT EXISTS (SELECT 1 FROM patient_service.patient_flag f
                                       WHERE f.tenant_id = m.tenant_id AND f.patient_id = m.id
                                         AND f.is_active AND f.deleted_at IS NULL
                                         AND f.flag_type IN ('VIP', 'MLC'))))
            """)
        .param("id", patient)
        .query((r, i) ->
            new Details(
                r.getObject("id", UUID.class),
                r.getString("uhid"),
                r.getString("full_name"),
                r.getString("gender"),
                r.getObject("date_of_birth", LocalDate.class),
                r.getObject("age_years", Integer.class),
                r.getString("primary_mobile"),
                r.getString("status"),
                r.getTimestamp("created_at").toInstant(),
                r.getBoolean("is_emergency")))
        .optional();
  }
}
