package com.arkaa.encounter.adapter.out.persistence;

import com.arkaa.encounter.application.EncounterRepository;
import com.arkaa.encounter.domain.CareEpisodeInput;
import com.arkaa.encounter.domain.EncounterInput;
import com.arkaa.encounter.domain.EncounterStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class EncounterStore implements EncounterRepository {
  private static final String ENCOUNTER =
      """
      id, facility_id, patient_id, encounter_type, department_id, attending_practitioner_id,
      payer_class, parent_encounter_id, care_episode_id, status, started_at, finished_at, version
      """;
  private static final String EPISODE =
      "id, facility_id, patient_id, episode_type, status, opened_at, closed_at, version";
  private final JdbcClient jdbc;

  public EncounterStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean activePatient(UUID tenant, UUID patient) {
    return jdbc.sql(
                """
                SELECT count(*) FROM encounter_service.patient_reference
                WHERE tenant_id = ? AND id = ? AND status = 'ACTIVE' AND deleted_at IS NULL
                """)
            .params(tenant, patient)
            .query(Integer.class)
            .single()
        == 1;
  }

  @Override
  public Optional<Encounter> find(UUID tenant, UUID id) {
    return jdbc.sql(
            "SELECT "
                + ENCOUNTER
                + " FROM encounter_service.encounter"
                + " WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL")
        .params(tenant, id)
        .query(EncounterStore::encounter)
        .optional();
  }

  @Override
  public Optional<Encounter> findByRequest(UUID tenant, UUID request) {
    return jdbc.sql(
            "SELECT "
                + ENCOUNTER
                + " FROM encounter_service.encounter WHERE tenant_id = ? AND request_key = ?")
        .params(tenant, request)
        .query(EncounterStore::encounter)
        .optional();
  }

  @Override
  public Optional<Encounter> insert(
      UUID tenant,
      UUID facility,
      UUID actor,
      UUID id,
      UUID request,
      EncounterInput input,
      Instant at) {
    return jdbc.sql(
            """
            INSERT INTO encounter_service.encounter
                (id, tenant_id, facility_id, patient_id, encounter_type, department_id,
                 attending_practitioner_id, payer_class, parent_encounter_id, care_episode_id,
                 status, started_at, request_key, created_by, updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'IN_PROGRESS', ?, ?, ?, ?)
            ON CONFLICT (tenant_id, request_key) DO NOTHING
            RETURNING
            """
                + ENCOUNTER)
        .param(id)
        .param(tenant)
        .param(facility)
        .param(input.patientId())
        .param(input.encounterType().name())
        .param(input.departmentId())
        .param(input.attendingPractitionerId())
        .param(input.payerClass().name())
        .param(input.parentEncounterId())
        .param(input.careEpisodeId())
        .param(Timestamp.from(at))
        .param(request)
        .param(actor)
        .param(actor)
        .query(EncounterStore::encounter)
        .optional();
  }

  @Override
  public Optional<Encounter> finish(
      UUID tenant, UUID actor, UUID id, long version, EncounterStatus status, Instant at) {
    return jdbc.sql(
            """
            UPDATE encounter_service.encounter
            SET status = ?, finished_at = ?, updated_by = ?
            WHERE tenant_id = ? AND id = ? AND version = ? AND deleted_at IS NULL
              AND status NOT IN ('COMPLETED', 'CANCELLED')
            RETURNING
            """
                + ENCOUNTER)
        .params(status.name(), Timestamp.from(at), actor, tenant, id, version)
        .query(EncounterStore::encounter)
        .optional();
  }

  @Override
  public Optional<CareEpisode> findEpisode(UUID tenant, UUID id) {
    return jdbc.sql(
            "SELECT "
                + EPISODE
                + " FROM encounter_service.care_episode"
                + " WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL")
        .params(tenant, id)
        .query(EncounterStore::episode)
        .optional();
  }

  @Override
  public Optional<CareEpisode> findEpisodeByRequest(UUID tenant, UUID request) {
    return jdbc.sql(
            "SELECT "
                + EPISODE
                + " FROM encounter_service.care_episode WHERE tenant_id = ? AND request_key = ?")
        .params(tenant, request)
        .query(EncounterStore::episode)
        .optional();
  }

  @Override
  public Optional<CareEpisode> insertEpisode(
      UUID tenant,
      UUID facility,
      UUID actor,
      UUID id,
      UUID request,
      CareEpisodeInput input,
      Instant at) {
    return jdbc.sql(
            """
            INSERT INTO encounter_service.care_episode
                (id, tenant_id, facility_id, patient_id, episode_type, opened_at, request_key,
                 created_by, updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id, request_key) DO NOTHING
            RETURNING
            """
                + EPISODE)
        .params(
            id,
            tenant,
            facility,
            input.patientId(),
            input.episodeType().name(),
            Timestamp.from(at),
            request,
            actor,
            actor)
        .query(EncounterStore::episode)
        .optional();
  }

  @Override
  public Optional<CareEpisode> closeEpisode(
      UUID tenant, UUID actor, UUID id, long version, Instant at) {
    return jdbc.sql(
            """
            UPDATE encounter_service.care_episode
            SET status = 'CLOSED', closed_at = ?, updated_by = ?
            WHERE tenant_id = ? AND id = ? AND version = ? AND status = 'OPEN'
              AND deleted_at IS NULL
            RETURNING
            """
                + EPISODE)
        .params(Timestamp.from(at), actor, tenant, id, version)
        .query(EncounterStore::episode)
        .optional();
  }

  private static Instant instant(ResultSet row, String column) throws SQLException {
    var value = row.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }

  private static Encounter encounter(ResultSet row, int index) throws SQLException {
    var details =
        new EncounterInput(
            row.getObject("patient_id", UUID.class),
            EncounterInput.Type.valueOf(row.getString("encounter_type")),
            row.getObject("department_id", UUID.class),
            row.getObject("attending_practitioner_id", UUID.class),
            EncounterInput.PayerClass.valueOf(row.getString("payer_class")),
            row.getObject("parent_encounter_id", UUID.class),
            row.getObject("care_episode_id", UUID.class));
    return new Encounter(
        row.getObject("id", UUID.class),
        row.getObject("facility_id", UUID.class),
        details,
        EncounterStatus.valueOf(row.getString("status")),
        instant(row, "started_at"),
        instant(row, "finished_at"),
        row.getLong("version"));
  }

  private static CareEpisode episode(ResultSet row, int index) throws SQLException {
    return new CareEpisode(
        row.getObject("id", UUID.class),
        row.getObject("facility_id", UUID.class),
        new CareEpisodeInput(
            row.getObject("patient_id", UUID.class),
            CareEpisodeInput.EpisodeType.valueOf(row.getString("episode_type"))),
        row.getString("status"),
        instant(row, "opened_at"),
        instant(row, "closed_at"),
        row.getLong("version"));
  }
}
