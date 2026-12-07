package com.arkaa.practitioner.adapter.out.persistence;

import com.arkaa.practitioner.application.PractitionerRepository;
import com.arkaa.practitioner.domain.PractitionerInput;
import com.arkaa.practitioner.domain.PractitionerInput.Engagement;
import com.arkaa.practitioner.domain.PractitionerInput.Type;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class PractitionerStore implements PractitionerRepository {
  private final JdbcClient jdbc;

  public PractitionerStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Profile> find(UUID tenant, UUID id) {
    return jdbc.sql(
            """
            SELECT id, practitioner_type, full_name, mobile, engagement_type, council_name,
                   registration_no, registration_valid_to, status, version
            FROM practitioner_service.practitioner_master
            WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL
            """)
        .params(tenant, id)
        .query(PractitionerStore::profile)
        .optional();
  }

  @Override
  public Optional<Profile> findByRequest(UUID tenant, UUID request) {
    return jdbc.sql(
            """
            SELECT id, practitioner_type, full_name, mobile, engagement_type, council_name,
                   registration_no, registration_valid_to, status, version
            FROM practitioner_service.practitioner_master
            WHERE tenant_id = ? AND request_key = ?
            """)
        .params(tenant, request)
        .query(PractitionerStore::profile)
        .optional();
  }

  @Override
  public Optional<Profile> insert(
      UUID tenant, UUID actor, UUID id, UUID request, PractitionerInput input) {
    return jdbc.sql(
            """
            INSERT INTO practitioner_service.practitioner_master
                (id, tenant_id, request_key, practitioner_type, full_name, mobile, engagement_type,
                 council_name, registration_no, registration_valid_to, created_by, updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id, request_key) DO NOTHING
            RETURNING id, practitioner_type, full_name, mobile, engagement_type, council_name,
                      registration_no, registration_valid_to, status, version
            """)
        .param(id)
        .param(tenant)
        .param(request)
        .param(input.practitionerType().name())
        .param(input.fullName())
        .param(input.mobile())
        .param(input.engagementType().name())
        .param(input.council())
        .param(input.registrationNumber())
        .param(input.registrationValidThrough())
        .param(actor)
        .param(actor)
        .query(PractitionerStore::profile)
        .optional();
  }

  private static Profile profile(ResultSet row, int index) throws SQLException {
    var details =
        new PractitionerInput(
            Type.valueOf(row.getString("practitioner_type")),
            row.getString("full_name"),
            row.getString("mobile"),
            Engagement.valueOf(row.getString("engagement_type")),
            row.getString("council_name"),
            row.getString("registration_no"),
            row.getObject("registration_valid_to", LocalDate.class));
    return new Profile(
        row.getObject("id", UUID.class), details, row.getString("status"), row.getLong("version"));
  }
}
