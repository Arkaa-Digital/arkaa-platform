package com.arkaa.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.workflow.application.PipelineDefinition;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PipelineDefinitionTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final JsonMapper JSON = new JsonMapper();
  private final PipelineDefinition validator =
      new PipelineDefinition(
          (tenant, connector, kind) -> tenant.equals(TENANT) && connector.equals("demo"));

  @Test
  void dryRunUsesSamplesAndSkipsDestinations() {
    var pipeline =
        validator.compile(
            TENANT,
            JSON.readTree(
                """
                {"schemaVersion":1,"code":"example","steps":[{"kind":"source","connector":"demo"},
                 {"kind":"filter","expression":"row.count > 1"},
                 {"kind":"map","expression":"{'total': row.count * 2}"},
                 {"kind":"validate","expression":"row.total > 0"},
                 {"kind":"write","connector":"demo"},{"kind":"dump-file","connector":"demo"}]}
                """));
    assertEquals(
        List.of(Map.of("total", 6L)),
        pipeline.dryRun(List.of(Map.of("count", 1), Map.of("count", 3)), Map.of()));
  }

  @Test
  void lookupAndAggregationReadOnlySuppliedRows() {
    var pipeline =
        validator.compile(
            TENANT,
            JSON.readTree(
                """
                {"schemaVersion":1,"code":"example","steps":[{"kind":"source","connector":"demo"},
                  {"kind":"lookup","connector":"demo","expression":"{'id': row.id, 'label': reference[0].label}"},
                  {"kind":"aggregate","expression":"[{'count': size(rows), 'label': rows[0].label}]"}]}
                """));
    assertEquals(
        List.of(Map.of("count", 1L, "label", "Sample")),
        pipeline.dryRun(
            List.of(Map.of("id", 1)), Map.of("demo", List.of(Map.of("label", "Sample")))));
    var error =
        assertThrows(
            PipelineDefinition.Invalid.class,
            () -> pipeline.dryRun(List.of(Map.of("id", 1)), Map.of()));
    assertEquals(List.of("/steps/1: sample evaluation failed"), error.errors());
  }

  @Test
  void reportsSchemaConnectorAndExpressionErrors() {
    var error =
        assertThrows(
            PipelineDefinition.Invalid.class,
            () ->
                validator.compile(
                    TENANT,
                    JSON.readTree(
                        """
                        {"schemaVersion":1,"code":"invalid","steps":[{"kind":"source","connector":"/tmp/raw"},
                         {"kind":"write","connector":"unknown"},{"kind":"lookup","connector":"https://example.test/raw","expression":"row"},
                         {"kind":"filter","expression":"'not a boolean'"}],"destination":"raw"}
                        """)));
    assertTrue(error.errors().stream().anyMatch(message -> message.contains("destination")));
    for (int i = 0; i < 4; i++) {
      int step = i;
      assertTrue(
          error.errors().stream()
              .anyMatch(message ->
                  message.contains("/steps/" + step) || message.contains("steps[" + step + "]")));
    }
  }

  @Test
  void rejectsMissingOrUnsupportedSchemaVersions() {
    for (String prefix : List.of("", "\"schemaVersion\":2,")) {
      var definition =
          JSON.readTree(
              "{"
                  + prefix
                  + "\"code\":\"example\",\"steps\":[{\"kind\":\"source\",\"connector\":\"demo\"}]}");
      var failure =
          assertThrows(
              PipelineDefinition.Invalid.class, () -> validator.compile(TENANT, definition));
      assertTrue(failure.errors().stream().anyMatch(message -> message.contains("schemaVersion")));
    }
  }

  @Test
  void connectorResolutionUsesTheCurrentTenant() {
    var error =
        assertThrows(
            PipelineDefinition.Invalid.class,
            () ->
                validator.compile(
                    UUID.randomUUID(),
                    JSON.readTree(
                        """
                        {"schemaVersion":1,"code":"sample","steps":[{"kind":"source","connector":"demo"}]}
                        """)));
    assertEquals(
        List.of("/steps/0/connector: an allowed tenant connector is required"), error.errors());
  }
}
