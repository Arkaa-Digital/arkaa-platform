package com.arkaa.workflow.application;

import com.arkaa.platform.persistence.PersistenceContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PipelineAdministration {
  private static final JsonMapper JSON = new JsonMapper();
  private final PipelineRepository store;
  private final PipelineDefinition pipelines;

  public PipelineAdministration(
      PipelineRepository store, PipelineDefinition.ConnectorDirectory connectors) {
    this.store = store;
    pipelines = new PipelineDefinition(connectors);
  }

  @Transactional
  public Map<String, Object> upload(JsonNode definition, String key) {
    compile(definition);
    String code = definition.get("code").asString();
    return Map.of("code", code, "version", store.upload(code, definition.toString(), key));
  }

  /** One page of the tenant's pipelines after the given code; one more row tells of a next page. */
  @Transactional(readOnly = true)
  public List<PipelineRepository.Summary> list(String after, int limit) {
    return store.list(after, limit);
  }

  @Transactional(readOnly = true)
  public Optional<JsonNode> find(String code, int version) {
    return store.find(code, version).map(JSON::readTree);
  }

  @Transactional(readOnly = true)
  public Optional<List<Map<String, Object>>> dryRun(
      String code,
      int version,
      List<Map<String, Object>> rows,
      Map<String, List<Map<String, Object>>> references) {
    return find(code, version).map(definition -> compile(definition).dryRun(rows, references));
  }

  @Transactional
  public boolean publish(
      String code,
      int version,
      List<Map<String, Object>> rows,
      Map<String, List<Map<String, Object>>> references) {
    if (rows == null || rows.isEmpty()) {
      throw new PipelineDefinition.Invalid(List.of("/rows: publication requires sample rows"));
    }
    return dryRun(code, version, rows, references).isPresent() && store.publish(code, version);
  }

  private PipelineDefinition.Compiled compile(JsonNode definition) {
    return pipelines.compile(PersistenceContext.require().tenant().tenantId(), definition);
  }
}
