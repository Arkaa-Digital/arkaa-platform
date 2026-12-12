package com.arkaa.configuration.adapter.out.persistence;

import com.arkaa.configuration.application.SettingsCatalog;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class SettingsCatalogStore implements SettingsCatalog.Store {
  private static final String EFFECTIVE =
      """
      SELECT catalog.config_key, catalog.is_sensitive, catalog.requires_approval,
             coalesce(choice.scope_level, 'PLATFORM') AS source,
             CASE WHEN catalog.is_sensitive THEN 'null'::jsonb
                  ELSE coalesce(choice.value, catalog.default_value) END::text AS resolved_value
      FROM configuration_service.config_key_master AS catalog
      LEFT JOIN LATERAL (
          SELECT latest.scope_level, latest.value FROM (
          SELECT DISTINCT ON (value.scope_level) value.scope_level, value.value, value.is_cleared
          FROM configuration_service.config_value AS value
          WHERE value.tenant_id = :tenant AND value.config_key = catalog.config_key
            AND value.scope_level = ANY(catalog.scope_levels)
            AND value.effective_from <= :at AND value.deleted_at IS NULL
            AND (value.scope_level = 'TENANT'
                 OR (value.scope_level = 'FACILITY' AND value.scope_id = :facility)
                 OR (value.scope_level = 'DEPARTMENT' AND value.scope_id = :department
                     AND (value.facility_id IS NULL OR value.facility_id = :facility)))
          ORDER BY value.scope_level, value.effective_from DESC
          ) AS latest
          WHERE NOT latest.is_cleared
          ORDER BY CASE latest.scope_level WHEN 'DEPARTMENT' THEN 0 WHEN 'FACILITY' THEN 1 ELSE 2 END
          LIMIT 1
      ) AS choice ON true
      WHERE catalog.deleted_at IS NULL AND catalog.is_shared
      """;
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  private final JdbcClient jdbc;

  public SettingsCatalogStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<SettingsCatalog.Effective> list(
      SettingsCatalog.Scope scope, String module, String after, Instant at, int limit) {
    return effective(
            """
            AND catalog.module_code = :module AND catalog.config_key > :after
            ORDER BY catalog.config_key LIMIT :limit
            """,
            scope,
            at)
        .param("module", module)
        .param("after", after)
        .param("limit", limit)
        .query(SettingsCatalogStore::row)
        .list();
  }

  @Override
  public Optional<SettingsCatalog.Effective> find(
      SettingsCatalog.Scope scope, String key, Instant at) {
    return effective(" AND catalog.config_key = :key", scope, at)
        .param("key", key)
        .query(SettingsCatalogStore::row)
        .optional();
  }

  private JdbcClient.StatementSpec effective(
      String predicate, SettingsCatalog.Scope scope, Instant at) {
    return jdbc.sql(EFFECTIVE + predicate)
        .param("tenant", scope.tenant())
        .param("facility", scope.facility())
        .param("department", scope.department())
        .param("at", at.atOffset(ZoneOffset.UTC));
  }

  private static SettingsCatalog.Effective row(ResultSet row, int index) throws SQLException {
    return new SettingsCatalog.Effective(
        row.getString("config_key"),
        JSON.readTree(row.getString("resolved_value")),
        SettingsCatalog.Level.valueOf(row.getString("source")),
        row.getBoolean("is_sensitive"),
        row.getBoolean("requires_approval"));
  }
}
