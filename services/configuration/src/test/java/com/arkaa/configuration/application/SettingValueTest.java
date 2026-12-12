package com.arkaa.configuration.application;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SettingValueTest {
  private final JsonMapper json = new JsonMapper();

  @Test
  void validatesNumericTypeAndRangeWithoutRounding() {
    var limits = json.readTree("{\"min\":1,\"max\":3}");
    assertDoesNotThrow(() -> SettingValue.validate("INT", limits, json.readTree("2")));
    assertThrows(
        SettingValue.Invalid.class,
        () -> SettingValue.validate("INT", limits, json.readTree("2.5")));
    assertThrows(
        SettingValue.Invalid.class,
        () -> SettingValue.validate("DECIMAL", limits, json.readTree("3.001")));
  }

  @Test
  void checksEnumeratedValuesAndRejectsUnsupportedConstraints() {
    var values = json.readTree("[\"A\",\"B\"]");
    assertDoesNotThrow(() -> SettingValue.validate("ENUM", values, json.readTree("\"B\"")));
    assertThrows(
        SettingValue.Invalid.class,
        () -> SettingValue.validate("ENUM", values, json.readTree("\"C\"")));
    assertThrows(
        SettingValue.Invalid.class,
        () -> SettingValue.validate("BOOL", null, json.readTree("\"false\"")));
    assertThrows(
        SettingValue.Invalid.class,
        () ->
            SettingValue.validate(
                "STRING", json.readTree("{\"other\":1}"), json.readTree("\"a\"")));
  }
}
