package com.arkaa.configuration.adapter.out.persistence;

import com.arkaa.configuration.application.SettingsChanges;
import com.arkaa.configuration.application.SettingsChanges.Action;
import com.arkaa.configuration.application.SettingsChanges.Policy;
import com.arkaa.configuration.application.SettingsChanges.Replay;
import com.arkaa.configuration.application.SettingsChanges.Target;
import com.arkaa.configuration.application.SettingsChanges.Version;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class SettingsRevisionStore implements SettingsChanges.Store {
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
  private static final String SCOPE =
      """
      SELECT id, value::text, is_cleared, effective_from, request_action, request_expected
      FROM configuration_service.config_value
      WHERE tenant_id = :tenant AND config_key = :key AND scope_level = :level
        AND scope_id IS NOT DISTINCT FROM CAST(:scope AS uuid) AND deleted_at IS NULL
        AND (:level <> 'DEPARTMENT' OR facility_id IS NULL OR facility_id = :facility)
      """;

  private final JdbcClient jdbc;

  public SettingsRevisionStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Policy> policy(String key) {
    return jdbc.sql(
            """
            SELECT data_type, allowed_values::text, scope_levels, is_sensitive, requires_approval
            FROM configuration_service.config_key_master
            WHERE config_key = ? AND deleted_at IS NULL AND is_shared
            """)
        .param(key)
        .query((row, index) -> {
          var definition = row.getString("allowed_values");
          var scopes = row.getArray("scope_levels");
          try {
            return new Policy(
                row.getString("data_type"),
                definition == null ? null : JSON.readTree(definition),
                Set.of((String[]) scopes.getArray()),
                row.getBoolean("is_sensitive"),
                row.getBoolean("requires_approval"));
          } finally {
            scopes.free();
          }
        })
        .optional();
  }

  @Override
  public void lock(Target target) {
    String tag =
        "setting:"
            + target.scope().tenant()
            + "/"
            + target.key()
            + "/"
            + target.level()
            + "/"
            + target.id();
    jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))::text")
        .param(tag)
        .query(String.class)
        .single();
  }

  @Override
  public Instant now() {
    return jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single().toInstant();
  }

  @Override
  public List<Version> versions(Target target, Instant before, int limit) {
    return scoped(
            SCOPE + " AND effective_from < :before ORDER BY effective_from DESC LIMIT :limit",
            target)
        .param("before", before.atOffset(ZoneOffset.UTC))
        .param("limit", limit)
        .query((row, index) -> version(row))
        .list();
  }

  @Override
  public Optional<Replay> replay(Target target, UUID request) {
    return scoped(SCOPE + " AND request_key = :request LIMIT 1", target)
        .param("request", request)
        .query((row, index) ->
            new Replay(
                Action.valueOf(row.getString("request_action")),
                row.getString("request_expected"),
                version(row)))
        .optional();
  }

  @Override
  public Version append(
      Target target, UUID actor, UUID request, String expected, Action action, Version version) {
    return scoped(
            """
            INSERT INTO configuration_service.config_value
                (id, tenant_id, facility_id, config_key, scope_level, scope_id, value, is_cleared,
                 effective_from, created_by, updated_by, request_key, request_action, request_expected)
            VALUES (:id, :tenant, CASE WHEN :level = 'TENANT' THEN NULL ELSE :facility END, :key,
                 :level, :scope, CAST(:value AS jsonb), :cleared, :at, :actor, :actor,
                 :request, :action, :expected)
            RETURNING id, value::text, is_cleared, effective_from
            """,
            target)
        .param("id", version.id())
        .param("value", JSON.writeValueAsString(version.value()))
        .param("cleared", version.cleared())
        .param("at", version.effectiveFrom().atOffset(ZoneOffset.UTC))
        .param("actor", actor)
        .param("request", request)
        .param("action", action.name())
        .param("expected", expected)
        .query((row, index) -> version(row))
        .single();
  }

  private JdbcClient.StatementSpec scoped(String sql, Target target) {
    return jdbc.sql(sql)
        .param("tenant", target.scope().tenant())
        .param("key", target.key())
        .param("level", target.level().name())
        .param("scope", target.id())
        .param("facility", target.scope().facility());
  }

  private static Version version(ResultSet row) throws SQLException {
    return new Version(
        row.getObject("id", UUID.class),
        row.getObject("effective_from", OffsetDateTime.class).toInstant(),
        JSON.readTree(row.getString("value")),
        row.getBoolean("is_cleared"));
  }
}
