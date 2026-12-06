package com.arkaa.workflow.adapter.in.web;

import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.workflow.application.PipelineDefinition;
import com.arkaa.workflow.application.PipelineDefinition.ConnectorDirectory;
import com.arkaa.workflow.application.PipelineRepository;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/workflow/v1/pipelines")
@Transactional
@PreAuthorize("T(com.arkaa.workflow.adapter.in.web.PipelineController).mayEdit(authentication)")
public class PipelineController {
  private static final JsonMapper JSON = new JsonMapper();
  private final PipelineRepository store;
  private final PipelineDefinition pipelines;

  public PipelineController(PipelineRepository store, ConnectorDirectory connectors) {
    this.store = store;
    pipelines = new PipelineDefinition(connectors);
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public Map<String, Object> upload(
      @RequestBody JsonNode definition, @RequestHeader("Idempotency-Key") String key) {
    requireKey(key);
    compile(definition);
    String code = definition.get("code").asString();
    return Map.of("code", code, "version", store.upload(code, definition.toString(), key));
  }

  @GetMapping("/{code}/versions/{version}")
  @Transactional(readOnly = true)
  public JsonNode get(@PathVariable String code, @PathVariable int version) {
    return store
        .find(code, version)
        .map(JSON::readTree)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
  }

  @PostMapping("/{code}/versions/{version}:dry-run")
  @Transactional(readOnly = true)
  public List<Map<String, Object>> dryRun(
      @PathVariable String code,
      @PathVariable int version,
      @RequestBody Samples samples,
      @RequestHeader("Idempotency-Key") String key) {
    requireKey(key);
    return evaluation(get(code, version), samples);
  }

  @PostMapping("/{code}/versions/{version}:publish")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void publish(
      @PathVariable String code,
      @PathVariable int version,
      @RequestBody Samples samples,
      @RequestHeader("Idempotency-Key") String key,
      @AuthenticationPrincipal Jwt token) {
    if (!tenantAdmin(token)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    requireKey(key);
    if (samples.rows == null || samples.rows.isEmpty()) {
      throw new PipelineDefinition.Invalid(List.of("/rows: publication requires sample rows"));
    }
    evaluation(get(code, version), samples);
    if (!store.publish(code, version)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
  }

  @ExceptionHandler(PipelineRepository.KeyReuse.class)
  public ProblemDetail conflict(PipelineRepository.KeyReuse failure) {
    var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, failure.getMessage());
    problem.setProperty("code", "HUB-UPLOAD-KEY-REUSED");
    return problem;
  }

  public static boolean mayEdit(Authentication authentication) {
    return authentication instanceof JwtAuthenticationToken token
        && (tenantAdmin(token.getToken())
            || RequestDataScope.require().permissions().get("HUB.EDITOR.EDIT")
                == RequestDataScope.Scope.TENANT);
  }

  private static boolean tenantAdmin(Jwt token) {
    var realm = token == null ? null : token.getClaim("realm_access");
    return realm instanceof Map<?, ?> claims
        && claims.get("roles") instanceof Collection<?> roles
        && roles.contains("tenant-admin");
  }

  private List<Map<String, Object>> evaluation(JsonNode definition, Samples samples) {
    return compile(definition).dryRun(samples.rows, samples.references);
  }

  private static void requireKey(String key) {
    if (key.isBlank() || key.length() > 128) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid request key");
    }
  }

  @ExceptionHandler(PipelineDefinition.Invalid.class)
  public ProblemDetail invalid(PipelineDefinition.Invalid failure) {
    var problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, failure.getMessage());
    problem.setProperty("code", "HUB-PIPELINE-INVALID");
    problem.setProperty("errors", failure.errors());
    return problem;
  }

  private PipelineDefinition.Compiled compile(JsonNode definition) {
    return pipelines.compile(PersistenceContext.require().tenant().tenantId(), definition);
  }

  public static final class Samples {
    private final List<Map<String, Object>> rows;
    private final Map<String, List<Map<String, Object>>> references;

    public Samples(
        @JsonProperty("rows") List<Map<String, Object>> rows,
        @JsonProperty("references") Map<String, List<Map<String, Object>>> references) {
      this.rows = rows == null ? null : Collections.unmodifiableList(new ArrayList<>(rows));
      this.references =
          references == null
              ? Map.of()
              : Collections.unmodifiableMap(new LinkedHashMap<>(references));
    }
  }
}
