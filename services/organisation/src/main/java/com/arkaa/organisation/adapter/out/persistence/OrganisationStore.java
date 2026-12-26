package com.arkaa.organisation.adapter.out.persistence;

import com.arkaa.organisation.application.Organisation;
import com.arkaa.platform.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

public final class OrganisationStore implements Organisation {
  private static final String FACILITY = "organisation_service.facility_master";
  private static final String PROFILE_COLUMNS =
      "code, legal_name, display_name, primary_contact, version";
  private static final String FACILITY_COLUMNS =
      "id, code, name, facility_type, address, state_code, timezone, gstin, status, inactive_from, version";
  private final JdbcOperations jdbc;
  private final JsonMapper json = new JsonMapper();

  public OrganisationStore(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Profile> profile() {
    return jdbc
        .query(
            "SELECT " + PROFILE_COLUMNS + " FROM organisation_service.tenant_master WHERE id = ?",
            profileRow(),
            scope().tenant().tenantId())
        .stream()
        .findFirst();
  }

  @Override
  public Optional<Profile> updateProfile(ProfileInput input, long expectedVersion) {
    return jdbc
        .query(
            """
            UPDATE organisation_service.tenant_master SET legal_name = ?, display_name = ?,
            primary_contact = ?::jsonb, updated_by = ?, updated_at = now(), version = version + 1
            WHERE id = ? AND version = ? RETURNING
            """
                + PROFILE_COLUMNS,
            profileRow(),
            input.legalName(),
            input.displayName(),
            json.writeValueAsString(input.primaryContact()),
            scope().actorId(),
            scope().tenant().tenantId(),
            expectedVersion)
        .stream()
        .findFirst();
  }

  @Override
  public List<Facility> search(String term, String cursor) {
    return jdbc.query(
        "SELECT "
            + FACILITY_COLUMNS
            + " FROM "
            + FACILITY
            + """
             WHERE tenant_id = ? AND deleted_at IS NULL AND code > ?
             AND (strpos(lower(name), lower(?)) > 0 OR strpos(lower(code), lower(?)) > 0 OR ? = '')
             ORDER BY code LIMIT 201
            """,
        facilityRow(),
        scope().tenant().tenantId(),
        cursor,
        term,
        term,
        term);
  }

  @Override
  public Optional<Facility> facility(UUID id) {
    return jdbc
        .query(
            "SELECT "
                + FACILITY_COLUMNS
                + " FROM "
                + FACILITY
                + " WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL",
            facilityRow(),
            scope().tenant().tenantId(),
            id)
        .stream()
        .findFirst();
  }

  @Override
  public void auditExport(
      UUID exportId, UUID facilityId, String entityType, List<UUID> recordIds) {
    var actor = scope().actorId();
    jdbc.update(
        """
        INSERT INTO organisation_service.organisation_access
          (id, tenant_id, facility_id, export_id, entity_type, record_ids, created_by, updated_by)
        VALUES (gen_random_uuid(), ?, ?, ?, ?, CAST(? AS uuid[]), ?, ?)
        """,
        scope().tenant().tenantId(),
        facilityId,
        exportId,
        entityType,
        "{" + String.join(",", recordIds.stream().map(UUID::toString).toList()) + "}",
        actor,
        actor);
  }

  @Override
  public boolean claimBackfill(String name) {
    var actor = scope().actorId();
    return jdbc.update(
            """
            INSERT INTO organisation_service.event_backfill
              (id, tenant_id, name, created_by, updated_by)
            VALUES (gen_random_uuid(), ?, ?, ?, ?)
            ON CONFLICT (tenant_id, name) DO NOTHING
            """,
            scope().tenant().tenantId(),
            name,
            actor,
            actor)
        == 1;
  }

  @Override
  public Facility create(UUID id, FacilityInput input, String requestKey) {
    var tenant = scope().tenant().tenantId();
    var actor = scope().actorId();
    var hash = hash(input);
    var inserted =
        jdbc.query(
            """
            INSERT INTO organisation_service.facility_master
              (id, tenant_id, code, name, facility_type, address, state_code, timezone, gstin,
               created_by, updated_by, request_key, request_hash)
            VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id, request_key) DO NOTHING
            RETURNING
            """
                + FACILITY_COLUMNS,
            facilityRow(),
            id,
            tenant,
            input.code(),
            input.name(),
            input.type(),
            json.writeValueAsString(input.address()),
            input.stateCode(),
            input.timezone(),
            input.gstin(),
            actor,
            actor,
            requestKey,
            hash);
    if (!inserted.isEmpty()) return inserted.getFirst();
    return jdbc
        .query(
            "SELECT "
                + FACILITY_COLUMNS
                + " FROM "
                + FACILITY
                + " WHERE tenant_id = ? AND request_key = ? AND request_hash = ?",
            facilityRow(),
            tenant,
            requestKey,
            hash)
        .stream()
        .findFirst()
        .orElseThrow(() -> new Conflict("Request key already used for a different facility"));
  }

  @Override
  public Optional<Facility> update(UUID id, FacilityInput input, long expectedVersion) {
    var result =
        jdbc
            .query(
                """
                UPDATE organisation_service.facility_master SET name = ?, facility_type = ?, address = ?::jsonb,
                  state_code = ?, timezone = ?, gstin = ?, updated_by = ?, updated_at = now(), version = version + 1
                WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL AND status = 'ACTIVE' AND version = ? AND code = ? RETURNING
                """
                    + FACILITY_COLUMNS,
                facilityRow(),
                input.name(),
                input.type(),
                json.writeValueAsString(input.address()),
                input.stateCode(),
                input.timezone(),
                input.gstin(),
                scope().actorId(),
                scope().tenant().tenantId(),
                id,
                expectedVersion,
                input.code())
            .stream()
            .findFirst();
    return result;
  }

  @Override
  public Optional<DeactivationResult> deactivate(UUID id, LocalDate effectiveDate) {
    var existing = facility(id);
    if (existing.isEmpty()) return Optional.empty();
    var detail = existing.get();
    if (detail.inactiveFrom() != null && !detail.inactiveFrom().equals(effectiveDate)) {
      throw new Conflict("Facility already has a different effective deactivation date");
    }
    var changed =
        jdbc.query(
            """
            UPDATE organisation_service.facility_master SET status = 'INACTIVE', inactive_from = ?,
              updated_by = ?, updated_at = now(), version = version + 1
            WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL AND status = 'ACTIVE'
              AND ? <= (now() AT TIME ZONE timezone)::date
            RETURNING
            """
                + FACILITY_COLUMNS,
            facilityRow(),
            effectiveDate,
            scope().actorId(),
            scope().tenant().tenantId(),
            id,
            effectiveDate);
    if (!changed.isEmpty()) return Optional.of(new DeactivationResult(changed.getFirst(), true));
    var latest = facility(id);
    if (latest.isPresent() && effectiveDate.equals(latest.get().inactiveFrom()))
      return latest.map(row -> new DeactivationResult(row, false));
    throw new Conflict("Facility cannot be deactivated on the requested date");
  }

  private RowMapper<Profile> profileRow() {
    return (row, index) ->
        new Profile(
            row.getString(1),
            new ProfileInput(
                row.getString(2),
                row.getString(3),
                json.readValue(row.getString(4), new TypeReference<Map<String, Object>>() {})),
            row.getLong(5));
  }

  private RowMapper<Facility> facilityRow() {
    return (row, index) ->
        new Facility(
            row.getObject(1, UUID.class),
            new FacilityInput(
                row.getString(2),
                row.getString(3),
                row.getString(4),
                json.readValue(row.getString(5), new TypeReference<Map<String, Object>>() {}),
                row.getString(6),
                row.getString(7),
                row.getString(8)),
            row.getString(9),
            row.getObject(10, LocalDate.class),
            row.getLong(11));
  }

  private String hash(FacilityInput input) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(json.writeValueAsString(input).getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException failure) {
      throw new IllegalStateException("Request digest unavailable", failure);
    }
  }

  private static PersistenceContext scope() {
    return PersistenceContext.require();
  }
}
