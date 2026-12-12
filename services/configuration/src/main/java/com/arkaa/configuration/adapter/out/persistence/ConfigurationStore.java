package com.arkaa.configuration.adapter.out.persistence;

import com.arkaa.configuration.application.ExtValidator.Field;
import com.arkaa.configuration.application.ExtValidator.FieldSource;
import com.arkaa.configuration.application.ExtValidator.Type;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class ConfigurationStore implements FieldSource {
  private final JdbcOperations jdbc;
  private final JsonMapper json =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  public ConfigurationStore(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  /** Resolve within a tenant transaction using scope identifiers from trusted context. */
  public JsonNode resolve(String key, UUID facility, UUID department, Instant at) {
    return findEffective(key, facility, department, at)
        .orElseThrow(() -> new IllegalArgumentException("Unknown configuration key"));
  }

  Optional<JsonNode> findEffective(String key, UUID facility, UUID department, Instant at) {
    if (facility == null && department != null) {
      throw new IllegalArgumentException("A department requires a facility");
    }
    return jdbc
        .query(
            """
            SELECT coalesce((
                SELECT latest.value FROM (
                SELECT DISTINCT ON (v.scope_level) v.scope_level, v.value, v.is_cleared
                FROM configuration_service.config_value v
                WHERE v.config_key = k.config_key
                  AND v.scope_level = ANY (k.scope_levels)
                  AND v.effective_from <= ? AND v.deleted_at IS NULL
                  AND (v.scope_level = 'TENANT'
                    OR (v.scope_level = 'FACILITY' AND v.scope_id = ?)
                    OR (v.scope_level = 'DEPARTMENT' AND v.scope_id = ?))
                ORDER BY v.scope_level, v.effective_from DESC
                ) AS latest
                WHERE NOT latest.is_cleared
                ORDER BY CASE latest.scope_level WHEN 'DEPARTMENT' THEN 0 WHEN 'FACILITY' THEN 1 ELSE 2 END
                LIMIT 1
            ), k.default_value)
            FROM configuration_service.config_key_master k WHERE k.config_key = ?
            """,
            (row, index) -> json.readTree(row.getString(1)),
            at.atOffset(ZoneOffset.UTC),
            facility,
            department,
            key)
        .stream()
        .findFirst();
  }

  @Override
  public List<Field> fields(String entityType) {
    return jdbc.query(
        """
        SELECT field_key, data_type, validation, required_rule, options_indicator_code
        FROM configuration_service.custom_field_master
        WHERE entity_type = ? AND is_active AND deleted_at IS NULL
        ORDER BY field_key
        """,
        (row, index) -> {
          var rules = row.getString("validation");
          return new Field(
              row.getString("field_key"),
              Type.valueOf(row.getString("data_type")),
              rules == null ? json.createObjectNode() : json.readTree(rules),
              row.getString("required_rule"),
              row.getString("options_indicator_code"));
        },
        entityType);
  }
}
