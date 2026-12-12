package com.arkaa.practitioner.adapter.out.persistence;

import com.arkaa.practitioner.application.AssignmentPolicy;
import com.arkaa.practitioner.application.PractitionerRepository;
import com.arkaa.practitioner.domain.PractitionerInput;
import com.arkaa.practitioner.domain.PractitionerInput.Engagement;
import com.arkaa.practitioner.domain.PractitionerInput.Type;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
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

  @Override
  public List<Assignment> assignments(UUID tenant, UUID practitioner) {
    return jdbc.sql(
            """
            SELECT facility_id, department_id, valid_from, valid_to, is_primary, can_admit, can_operate, approval_id
            FROM practitioner_service.practitioner_facility_map
            WHERE tenant_id=? AND practitioner_id=? AND deleted_at IS NULL ORDER BY id
            """)
        .params(tenant, practitioner)
        .query((r, i) ->
            new Assignment(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getObject(8, UUID.class),
                r.getObject(3, LocalDate.class),
                r.getObject(4, LocalDate.class),
                r.getBoolean(5),
                r.getBoolean(6),
                r.getBoolean(7)))
        .list();
  }

  @Override
  public Optional<AssignmentPolicy.Credential> evidence(
      UUID tenant, UUID practitioner, Assignment a) {
    return jdbc.sql(
            """
            SELECT c.tenant_id,c.facility_id,c.practitioner_id,c.id,c.approved,c.valid_from,c.valid_to
            FROM practitioner_service.credential_approval c
            JOIN practitioner_service.department_location d ON d.tenant_id=c.tenant_id
              AND d.id=c.department_id AND d.facility_id=c.facility_id
            JOIN practitioner_service.practitioner_master p ON p.tenant_id=c.tenant_id
              AND p.id=c.practitioner_id
            WHERE c.tenant_id=? AND c.practitioner_id=? AND c.id=? AND d.id=? AND d.facility_id=?
              AND p.deleted_at IS NULL AND d.deleted_at IS NULL AND c.deleted_at IS NULL
              AND (c.can_admit OR NOT ?) AND (c.can_operate OR NOT ?)
            """)
        .params(
            tenant,
            practitioner,
            a.approvalId(),
            a.departmentId(),
            a.facilityId(),
            a.canAdmit(),
            a.canOperate())
        .query((r, i) ->
            new AssignmentPolicy.Credential(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getObject(3, UUID.class),
                r.getObject(4, UUID.class),
                r.getBoolean(5),
                r.getObject(6, LocalDate.class),
                r.getObject(7, LocalDate.class)))
        .optional();
  }

  @Override
  public boolean assign(UUID tenant, UUID actor, UUID practitioner, UUID id, Assignment a) {
    return jdbc.sql(
                """
                INSERT INTO practitioner_service.practitioner_facility_map
                  (id,tenant_id,practitioner_id,facility_id,department_id,approval_id,is_primary,
                   can_admit,can_operate,valid_from,valid_to,created_by,updated_by)
                SELECT ?,c.tenant_id,c.practitioner_id,c.facility_id,c.department_id,c.id,?,?,?,?,?,?,?
                FROM practitioner_service.credential_approval c
                JOIN practitioner_service.department_location d ON d.tenant_id=c.tenant_id
                  AND d.id=c.department_id AND d.facility_id=c.facility_id
                JOIN practitioner_service.practitioner_master p ON p.tenant_id=c.tenant_id
                  AND p.id=c.practitioner_id
                WHERE c.tenant_id=? AND c.practitioner_id=? AND c.id=? AND d.id=? AND d.facility_id=?
                  AND p.deleted_at IS NULL AND d.deleted_at IS NULL AND c.deleted_at IS NULL
                  AND c.approved AND (c.can_admit OR NOT ?) AND (c.can_operate OR NOT ?)
                  AND c.valid_from<=? AND c.valid_to>=?
                """)
            .params(
                id,
                a.primary(),
                a.canAdmit(),
                a.canOperate(),
                a.validFrom(),
                a.validTo(),
                actor,
                actor,
                tenant,
                practitioner,
                a.approvalId(),
                a.departmentId(),
                a.facilityId(),
                a.canAdmit(),
                a.canOperate(),
                a.validFrom(),
                a.validTo())
            .update()
        == 1;
  }
}
