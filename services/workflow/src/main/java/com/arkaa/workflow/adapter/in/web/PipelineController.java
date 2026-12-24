package com.arkaa.workflow.adapter.in.web;

import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.workflow.application.PipelineAdministration;
import com.arkaa.workflow.application.PipelineDefinition;
import com.arkaa.workflow.application.PipelineRepository;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/workflow/v1/pipelines")
@PreAuthorize(
    "T(com.arkaa.workflow.adapter.in.web.PipelineController).tenantPermission('HUB.EDITOR.EDIT')")
public class PipelineController {
  private static final Pattern CODE = Pattern.compile("[a-z][a-z0-9-]{0,59}");
  private final PipelineAdministration administration;

  public PipelineController(PipelineAdministration administration) {
    this.administration = administration;
  }

  /** HUB-S01 library (CORE-041): the tenant's pipelines in code order, without definitions. */
  @GetMapping
  public Map<String, Object> list(
      @RequestParam(required = false) String cursor, @RequestParam(defaultValue = "50") int limit) {
    if (limit < 1 || limit > 100) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page size");
    }
    var rows = administration.list(after(cursor), limit + 1);
    var items = new ArrayList<Map<String, Object>>();
    for (var row : rows.subList(0, Math.min(limit, rows.size()))) {
      var item = new LinkedHashMap<String, Object>();
      item.put("code", row.code());
      item.put("latestVersion", row.latestVersion());
      if (row.publishedVersion() != null) item.put("publishedVersion", row.publishedVersion());
      item.put("updatedAt", row.updatedAt().toString());
      items.add(item);
    }
    var page = new LinkedHashMap<String, Object>();
    page.put("items", items);
    if (rows.size() > limit) {
      page.put(
          "nextCursor",
          Base64.getUrlEncoder()
              .withoutPadding()
              .encodeToString(
                  items.getLast().get("code").toString().getBytes(StandardCharsets.UTF_8)));
    }
    return page;
  }

  private static String after(String cursor) {
    if (cursor == null) return "";
    try {
      if (cursor.length() <= 128) {
        String code = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        if (CODE.matcher(code).matches()) return code;
      }
    } catch (IllegalArgumentException malformed) {
      // answered as an invalid cursor below
    }
    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor");
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public Map<String, Object> upload(
      @RequestBody JsonNode definition, @RequestHeader("Idempotency-Key") String key) {
    requireKey(key);
    return administration.upload(definition, key);
  }

  @GetMapping("/{code}/versions/{version}")
  public JsonNode get(@PathVariable String code, @PathVariable int version) {
    return administration.find(code, version).orElseThrow(PipelineController::missing);
  }

  @PostMapping("/{code}/versions/{version}:dry-run")
  public List<Map<String, Object>> dryRun(
      @PathVariable String code,
      @PathVariable int version,
      @RequestBody Samples samples,
      @RequestHeader("Idempotency-Key") String key) {
    requireKey(key);
    return administration
        .dryRun(code, version, samples.rows, samples.references)
        .orElseThrow(PipelineController::missing);
  }

  @PostMapping("/{code}/versions/{version}:publish")
  @PreAuthorize(
      "T(com.arkaa.workflow.adapter.in.web.PipelineController).tenantPermission('HUB.PIPELINE.PUBLISH')")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void publish(
      @PathVariable String code,
      @PathVariable int version,
      @RequestBody Samples samples,
      @RequestHeader("Idempotency-Key") String key) {
    requireKey(key);
    if (!administration.publish(code, version, samples.rows, samples.references)) throw missing();
  }

  @ExceptionHandler(PipelineRepository.KeyReuse.class)
  public ProblemDetail conflict(PipelineRepository.KeyReuse failure) {
    var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, failure.getMessage());
    problem.setProperty("code", "HUB-UPLOAD-KEY-REUSED");
    return problem;
  }

  public static boolean tenantPermission(String permission) {
    return RequestDataScope.require().permissions().get(permission)
        == RequestDataScope.Scope.TENANT;
  }

  private static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND);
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
