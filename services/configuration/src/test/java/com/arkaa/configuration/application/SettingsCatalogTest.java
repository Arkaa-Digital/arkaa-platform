package com.arkaa.configuration.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SettingsCatalogTest {
  private static final JsonMapper JSON = new JsonMapper();
  private static final SettingsCatalog.Scope SCOPE =
      new SettingsCatalog.Scope(new UUID(0, 1), new UUID(0, 2), null);

  @Test
  void masksSensitiveValuesInListAndDetailWithoutChangingTheirSource() {
    var secret =
        new SettingsCatalog.Effective(
            "demo.secret",
            JSON.readTree("\"fixture\""),
            SettingsCatalog.Level.DEPARTMENT,
            true,
            true);
    var visible =
        new SettingsCatalog.Effective(
            "demo.visible", JSON.readTree("42"), SettingsCatalog.Level.PLATFORM, false, false);
    var catalog =
        new SettingsCatalog(
            new SettingsCatalog.Store() {
              @Override
              public List<SettingsCatalog.Effective> list(
                  SettingsCatalog.Scope scope, String module, String after, Instant at, int limit) {
                assertEquals(SCOPE, scope);
                assertEquals("CFG", module);
                return List.of(secret, visible);
              }

              @Override
              public Optional<SettingsCatalog.Effective> find(
                  SettingsCatalog.Scope scope, String key, Instant at) {
                return key.equals(secret.key()) ? Optional.of(secret) : Optional.empty();
              }
            });
    var values = catalog.list(SCOPE, "CFG", null, Instant.EPOCH).items();
    assertTrue(values.getFirst().value().isNull());
    assertEquals(SettingsCatalog.Level.DEPARTMENT, values.getFirst().source());
    assertTrue(values.getFirst().requiresApproval());
    assertEquals(42, values.getLast().value().asInt());
    assertFalse(values.getLast().sensitive());
    assertTrue(catalog.find(SCOPE, "demo.secret", Instant.EPOCH).value().isNull());
    assertThrows(
        SettingsCatalog.UnknownKey.class, () -> catalog.find(SCOPE, "demo.unknown", Instant.EPOCH));
    assertThrows(
        IllegalArgumentException.class, () -> catalog.list(SCOPE, "", null, Instant.EPOCH));
  }
}
