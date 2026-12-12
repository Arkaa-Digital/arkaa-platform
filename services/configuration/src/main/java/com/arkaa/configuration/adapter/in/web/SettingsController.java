package com.arkaa.configuration.adapter.in.web;

import com.arkaa.configuration.application.SettingValue;
import com.arkaa.configuration.application.SettingsCatalog;
import com.arkaa.configuration.application.SettingsCatalog.Level;
import com.arkaa.configuration.application.SettingsChanges;
import com.arkaa.configuration.application.SettingsChanges.Action;
import com.arkaa.configuration.application.SettingsChanges.Version;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequiresPermission;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/configuration/v1/settings")
public class SettingsController {
  private static final String OVERRIDE = "/{key}/overrides/{level}";
  private final SettingsCatalog settings;
  private final SettingsChanges changes;
  private final Clock clock;

  SettingsController(SettingsCatalog settings, SettingsChanges changes, Clock clock) {
    this.settings = settings;
    this.changes = changes;
    this.clock = clock;
  }

  @GetMapping
  @RequiresPermission("CFG.SETTINGS.VIEW")
  public ResponseEntity<SettingsCatalog.Page> list(
      @RequestParam String module, @RequestParam(required = false) String cursor) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(settings.list(scope(), module, cursor, clock.instant()));
  }

  @GetMapping("/{key}")
  @RequiresPermission("CFG.SETTINGS.VIEW")
  public ResponseEntity<SettingsCatalog.Effective> get(@PathVariable String key) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(settings.find(scope(), key, clock.instant()));
  }

  @GetMapping(OVERRIDE + "/versions")
  @RequiresPermission("CFG.SETTINGS.VIEW")
  public ResponseEntity<List<Version>> versions(
      @PathVariable String key,
      @PathVariable Level level,
      @RequestParam(required = false) Instant before) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(changes.history(scope(), key, level, before == null ? clock.instant() : before));
  }

  @PutMapping(OVERRIDE)
  @RequiresPermission("CFG.SETTINGS.EDIT")
  public ResponseEntity<Version> set(
      @PathVariable String key,
      @PathVariable Level level,
      @RequestHeader("Idempotency-Key") UUID request,
      @RequestHeader("If-Match") String match,
      @RequestBody JsonNode body) {
    return change(key, level, request, match, Action.SET, body.get("value"));
  }

  @DeleteMapping(OVERRIDE)
  @RequiresPermission("CFG.SETTINGS.EDIT")
  public ResponseEntity<Version> clear(
      @PathVariable String key,
      @PathVariable Level level,
      @RequestHeader("Idempotency-Key") UUID request,
      @RequestHeader("If-Match") String match) {
    return change(key, level, request, match, Action.CLEAR, null);
  }

  @PostMapping(OVERRIDE + "/rollback")
  @RequiresPermission("CFG.SETTINGS.EDIT")
  public ResponseEntity<Version> rollback(
      @PathVariable String key,
      @PathVariable Level level,
      @RequestHeader("Idempotency-Key") UUID request,
      @RequestHeader("If-Match") String match) {
    return change(key, level, request, match, Action.ROLLBACK, null);
  }

  private ResponseEntity<Version> change(
      String key, Level level, UUID request, String match, Action action, JsonNode value) {
    var identity = RequestDataScope.require();
    if (identity.permissions().get("CFG.SETTINGS.EDIT") != RequestDataScope.Scope.TENANT) {
      throw new AccessDeniedException("Tenant setting edit permission is required");
    }
    if (!match.matches("\"(none|[0-9a-f-]{36})\"")) {
      throw new IllegalArgumentException("Expected a quoted version or none");
    }
    var revision =
        changes.change(
            scope(),
            key,
            level,
            identity.actorId(),
            request,
            match.substring(1, match.length() - 1),
            action,
            value);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .eTag("\"" + revision.id() + "\"")
        .body(revision);
  }

  @ExceptionHandler(SettingValue.Invalid.class)
  ProblemDetail invalidValue() {
    return problem(HttpStatus.BAD_REQUEST, "CFG-INVALID-VALUE");
  }

  @ExceptionHandler(SettingsChanges.Conflict.class)
  ProblemDetail conflict(SettingsChanges.Conflict failure) {
    return problem(HttpStatus.CONFLICT, failure.code());
  }

  @ExceptionHandler(SettingsCatalog.UnknownKey.class)
  ProblemDetail missing() {
    return problem(HttpStatus.NOT_FOUND, "CFG-UNKNOWN-KEY");
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail invalid() {
    return problem(HttpStatus.BAD_REQUEST, "CFG-INVALID-SETTINGS-QUERY");
  }

  private static ProblemDetail problem(HttpStatus status, String code) {
    var problem = ProblemDetail.forStatus(status);
    problem.setProperty("code", code);
    return problem;
  }

  private static SettingsCatalog.Scope scope() {
    var request = RequestDataScope.require();
    return new SettingsCatalog.Scope(
        request.tenant().tenantId(), request.facility().facilityId(), request.departmentId());
  }
}
