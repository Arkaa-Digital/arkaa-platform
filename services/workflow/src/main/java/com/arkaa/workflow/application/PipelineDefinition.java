package com.arkaa.workflow.application;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import dev.cel.bundle.CelFactory;
import dev.cel.common.CelOptions;
import dev.cel.common.CelValidationException;
import dev.cel.common.types.ListType;
import dev.cel.common.types.MapType;
import dev.cel.common.types.SimpleType;
import dev.cel.runtime.CelEvaluationException;
import dev.cel.runtime.Program;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

public final class PipelineDefinition {
  private static final Schema SCHEMA = loadSchema();
  private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,59}");
  private static final Set<String> CONNECTED = Set.of("source", "lookup", "write", "dump-file");
  private static final Set<String> EXPRESSION =
      Set.of("filter", "map", "lookup", "aggregate", "validate");
  private static final MapType ROW = MapType.create(SimpleType.STRING, SimpleType.DYN);
  private static final ListType ROWS = ListType.create(ROW);
  private final ConnectorDirectory connectors;

  public PipelineDefinition(ConnectorDirectory connectors) {
    this.connectors = connectors;
  }

  private static Schema loadSchema() {
    try (var input = PipelineDefinition.class.getResourceAsStream("/pipeline.v1.schema.json")) {
      return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
          .getSchema(Objects.requireNonNull(input, "Pipeline schema resource is missing"));
    } catch (IOException failure) {
      throw new ExceptionInInitializerError(failure);
    }
  }

  @FunctionalInterface
  public interface ConnectorDirectory {
    boolean permits(UUID tenant, String connector, String kind);
  }

  public Compiled compile(UUID tenant, JsonNode definition) {
    var errors = new ArrayList<String>();
    SCHEMA
        .validate(definition)
        .forEach(error -> errors.add(error.getInstanceLocation() + ": " + error.getMessage()));
    var steps = new ArrayList<Step>();
    var definitions = definition.path("steps");
    if (definitions.isArray() && definitions.size() <= 32) {
      for (int i = 0; i < definitions.size(); i++) {
        var step = definitions.get(i);
        String path = "/steps/" + i;
        String kind = step.path("kind").asString("");
        String connector = step.path("connector").asString("");
        if (CONNECTED.contains(kind)) {
          if (!NAME.matcher(connector).matches() || !connectors.permits(tenant, connector, kind)) {
            errors.add(path + "/connector: an allowed tenant connector is required");
          }
        } else if (step.has("connector")) {
          errors.add(path + "/connector: this step does not take a connector");
        }
        Program program = null;
        if (EXPRESSION.contains(kind)) {
          String expression = step.path("expression").asString("");
          if (expression.isBlank() || expression.length() > 1024) {
            errors.add(path + "/expression: an expression of up to 1024 characters is required");
          } else {
            try {
              program = program(kind, expression);
            } catch (CelValidationException | CelEvaluationException invalid) {
              errors.add(path + "/expression: " + invalid.getMessage());
            }
          }
        } else if (step.has("expression")) {
          errors.add(path + "/expression: this step does not take an expression");
        }
        steps.add(new Step(kind, connector, program));
      }
    }
    if (!errors.isEmpty()) {
      throw new Invalid(errors);
    }
    return new Compiled(steps);
  }

  boolean permits(UUID tenant, String connector, String kind) {
    return connectors.permits(tenant, connector, kind);
  }

  private static Program program(String kind, String expression)
      throws CelValidationException, CelEvaluationException {
    var builder =
        CelFactory.standardCelBuilder()
            .setOptions(CelOptions.current().comprehensionMaxIterations(1000).build());
    if (kind.equals("aggregate")) {
      builder.addVar("rows", ROWS).setResultType(ROWS);
    } else {
      builder
          .addVar("row", ROW)
          .setResultType(kind.equals("filter") || kind.equals("validate") ? SimpleType.BOOL : ROW);
      if (kind.equals("lookup")) {
        builder.addVar("reference", ROWS);
      }
    }
    var cel = builder.build();
    return cel.createProgram(cel.compile(expression).getAst());
  }

  public static final class Invalid extends RuntimeException {
    private final List<String> errors;

    public Invalid(List<String> errors) {
      super("Pipeline validation failed");
      this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
      return errors;
    }
  }

  private record Step(String kind, String connector, Program program) {}

  public static final class Compiled {
    private final List<Step> steps;

    private Compiled(List<Step> steps) {
      this.steps = List.copyOf(steps);
    }

    int size() {
      return steps.size();
    }

    String kind(int index) {
      return steps.get(index).kind();
    }

    String connector(int index) {
      return steps.get(index).connector();
    }

    List<Map<String, Object>> apply(
        int index,
        List<Map<String, Object>> rows,
        Map<String, List<Map<String, Object>>> references) {
      var normalized = runtimeRows(rows);
      var input = new LinkedHashMap<String, List<Map<String, Object>>>();
      references.forEach((name, values) -> input.put(name, runtimeRows(values)));
      try {
        return runtimeRows(evaluate(steps.get(index), normalized, input));
      } catch (CelEvaluationException | IllegalArgumentException failure) {
        throw new Invalid(List.of("/steps/" + index + ": execution failed"));
      }
    }

    static List<Map<String, Object>> runtimeRows(List<Map<String, Object>> rows) {
      if (rows == null || rows.size() > 500 || rows.stream().anyMatch(Objects::isNull)) {
        throw new IllegalArgumentException("Invalid or oversized pipeline row set");
      }
      return rows.stream().map(Compiled::row).toList();
    }

    public List<Map<String, Object>> dryRun(
        List<Map<String, Object>> samples, Map<String, List<Map<String, Object>>> references) {
      if (samples == null
          || samples.stream().anyMatch(Objects::isNull)
          || references == null
          || references.values().stream()
              .anyMatch(values -> values == null || values.stream().anyMatch(Objects::isNull))) {
        throw new Invalid(List.of("Each sample set must be a list of row objects"));
      }
      if (samples.size() > 500
          || references.values().stream().anyMatch(values -> values.size() > 500)) {
        throw new Invalid(List.of("At most 500 rows may be supplied per sample set"));
      }
      List<Map<String, Object>> rows = samples.stream().map(Compiled::row).toList();
      var normalizedReferences = new LinkedHashMap<String, List<Map<String, Object>>>();
      references.forEach((key, values) ->
          normalizedReferences.put(key, values.stream().map(Compiled::row).toList()));
      for (int i = 0; i < steps.size(); i++) {
        try {
          rows = evaluate(steps.get(i), rows, normalizedReferences);
          if (rows.size() > 500) {
            throw new Invalid(List.of("A dry run cannot produce more than 500 rows"));
          }
        } catch (CelEvaluationException | IllegalArgumentException invalid) {
          throw new Invalid(List.of("/steps/" + i + ": sample evaluation failed"));
        }
      }
      return rows;
    }

    private static List<Map<String, Object>> evaluate(
        Step step,
        List<Map<String, Object>> rows,
        Map<String, List<Map<String, Object>>> references)
        throws CelEvaluationException {
      if (step.program() == null) {
        return rows;
      }
      if (step.kind().equals("aggregate")) {
        if (step.program().eval(Map.of("rows", rows)) instanceof List<?> aggregate) {
          return aggregate.stream().map(Compiled::row).toList();
        }
        throw new IllegalArgumentException("Expected an aggregate row list");
      }
      var output = new ArrayList<Map<String, Object>>();
      for (var row : rows) {
        var arguments =
            step.kind().equals("lookup")
                ? Map.of(
                    "row", row, "reference", references.getOrDefault(step.connector(), List.of()))
                : Map.<String, Object>of("row", row);
        Object value = step.program().eval(arguments);
        switch (step.kind()) {
          case "filter" -> {
            if (!(value instanceof Boolean include)) {
              throw new IllegalArgumentException("Expected a filter decision");
            }
            if (include) {
              output.add(row);
            }
          }
          case "validate" -> {
            if (!Boolean.TRUE.equals(value))
              throw new IllegalArgumentException("Validation failed");
            output.add(row);
          }
          default -> output.add(row(value));
        }
      }
      return List.copyOf(output);
    }

    private static Map<String, Object> row(Object value) {
      if (!(value instanceof Map<?, ?> result)) {
        throw new IllegalArgumentException("Expected a row");
      }
      var row = new LinkedHashMap<String, Object>();
      result.forEach((key, field) -> {
        if (!(key instanceof String label)) {
          throw new IllegalArgumentException("Expected a string field name");
        }
        row.put(label, normalize(field));
      });
      return Collections.unmodifiableMap(row);
    }

    private static Object normalize(Object value) {
      return switch (value) {
        case Byte _, Short _, Integer _ -> ((Number) value).longValue();
        case Float number -> number.doubleValue();
        case Map<?, ?> map -> row(map);
        case List<?> list -> list.stream().map(Compiled::normalize).toList();
        case null, default -> value;
      };
    }
  }
}
