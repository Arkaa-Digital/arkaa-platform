package com.arkaa.configuration.application;

import tools.jackson.databind.JsonNode;

public final class SettingValue {
  private SettingValue() {}

  public static void validate(String type, JsonNode constraints, JsonNode value) {
    if (value == null) {
      throw new Invalid();
    }
    boolean valid =
        switch (type) {
          case "STRING", "ENUM" -> value.isString();
          case "INT" -> value.isIntegralNumber();
          case "DECIMAL" -> value.isNumber();
          case "BOOL" -> value.isBoolean();
          case "JSON" -> true;
          default -> false;
        };
    if (!valid) {
      throw new Invalid();
    }
    if (constraints == null || constraints.isNull()) {
      if (type.equals("ENUM")) {
        throw new Invalid();
      }
      return;
    }
    if (constraints.isArray()) {
      for (var item : constraints) {
        if (item.equals(value)) {
          return;
        }
      }
      throw new Invalid();
    }
    if (!constraints.isObject()
        || !value.isNumber()
        || constraints.propertyNames().stream()
            .anyMatch(key -> !key.equals("min") && !key.equals("max"))) {
      throw new Invalid();
    }
    checkBound(constraints.get("min"), value, true);
    checkBound(constraints.get("max"), value, false);
  }

  private static void checkBound(JsonNode bound, JsonNode value, boolean minimum) {
    if (bound != null
        && (!bound.isNumber()
            || (minimum
                ? value.decimalValue().compareTo(bound.decimalValue()) < 0
                : value.decimalValue().compareTo(bound.decimalValue()) > 0))) {
      throw new Invalid();
    }
  }

  public static final class Invalid extends RuntimeException {
    public Invalid() {
      super("Value does not satisfy the setting definition");
    }
  }
}
