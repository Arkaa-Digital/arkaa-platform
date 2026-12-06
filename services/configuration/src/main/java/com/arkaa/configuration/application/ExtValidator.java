package com.arkaa.configuration.application;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;

public final class ExtValidator {
  public enum Type {
    TEXT,
    NUMBER,
    DATE,
    BOOL,
    DROPDOWN,
    MULTI_SELECT
  }

  public record Field(
      String key, Type type, JsonNode rules, String requiredRule, String indicatorCode) {}

  @FunctionalInterface
  public interface FieldSource {
    List<Field> fields(String entityType);
  }

  private final FieldSource source;

  public ExtValidator(FieldSource source) {
    this.source = source;
  }

  /** Evaluators use the caller's entity context and the current indicator options. */
  public List<String> validate(
      String entityType,
      JsonNode ext,
      Predicate<String> required,
      BiPredicate<String, String> option) {
    if (ext == null || !ext.isObject()) {
      return List.of("ext must be an object");
    }
    var errors = new ArrayList<String>();
    var definedKeys = new HashSet<String>();
    for (var field : source.fields(entityType)) {
      definedKeys.add(field.key());
      var value = ext.path(field.key());
      if (value.isMissingNode() || value.isNull()) {
        if (field.requiredRule() != null && required.test(field.requiredRule())) {
          errors.add(field.key() + " is required");
        }
      } else if (!valid(field, value, option)) {
        errors.add(field.key() + " has an invalid value");
      }
    }
    for (var key : ext.propertyNames()) {
      if (!definedKeys.contains(key)) {
        errors.add(key + " is not defined");
      }
    }
    return List.copyOf(errors);
  }

  private static boolean valid(Field field, JsonNode value, BiPredicate<String, String> option) {
    var rules = field.rules();
    return switch (field.type()) {
      case TEXT ->
          value.isString()
              && (!rules.has("maxLength")
                  || value.asString().codePoints().count() <= rules.get("maxLength").intValue())
              && (!rules.has("regex") || value.asString().matches(rules.get("regex").asString()));
      case NUMBER ->
          value.isNumber()
              && (!rules.has("min")
                  || value.decimalValue().compareTo(rules.get("min").decimalValue()) >= 0)
              && (!rules.has("max")
                  || value.decimalValue().compareTo(rules.get("max").decimalValue()) <= 0);
      case DATE -> value.isString() && isDate(value.asString());
      case BOOL -> value.isBoolean();
      case DROPDOWN -> allowed(field, value, option);
      case MULTI_SELECT ->
          value.isArray() && value.valueStream().allMatch(item -> allowed(field, item, option));
    };
  }

  private static boolean allowed(Field field, JsonNode value, BiPredicate<String, String> option) {
    return value.isString()
        && field.indicatorCode() != null
        && option.test(field.indicatorCode(), value.asString());
  }

  private static boolean isDate(String value) {
    try {
      LocalDate.parse(value);
      return true;
    } catch (DateTimeParseException invalid) {
      return false;
    }
  }
}
