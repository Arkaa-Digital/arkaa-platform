package com.arkaa.configuration.adapter.in.web;

import com.arkaa.configuration.application.GlobalIndicatorCatalog.Indicator;
import com.arkaa.configuration.application.GlobalIndicatorLookup.Option;
import com.arkaa.configuration.application.GlobalIndicators;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequiresPermission;
import java.util.List;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/configuration/v1/global-indicators")
public class GlobalIndicatorController {
  private static final String LABEL = "/{indicator}/values/{value}/label";
  private static final int PAGE_SIZE = 200;
  private final GlobalIndicators service;

  GlobalIndicatorController(GlobalIndicators service) {
    this.service = service;
  }

  @RequiresPermission("MDM.MASTER.VIEW")
  @GetMapping
  public Page<Indicator> list(
      @RequestParam String module, @RequestParam(required = false) String cursor) {
    return page(service.list(module), cursor, Indicator::code);
  }

  @RequiresPermission("MDM.MASTER.VIEW")
  @GetMapping("/{indicator}/values")
  public Page<Option> values(
      @PathVariable String indicator, @RequestParam(required = false) String cursor) {
    return page(service.values(indicator), cursor, Option::code);
  }

  @PutMapping(LABEL)
  @RequiresPermission("MDM.MASTER.EDIT")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void override(
      @PathVariable String indicator, @PathVariable String value, @RequestBody JsonNode input) {
    requireTenantEdit();
    var label = input.path("label");
    boolean labelOnly =
        !input.isObject() || input.propertyNames().stream().allMatch("label"::equals);
    service.override(indicator, value, label.isString() ? label.asString() : null, labelOnly);
  }

  @DeleteMapping(LABEL)
  @RequiresPermission("MDM.MASTER.EDIT")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void clear(@PathVariable String indicator, @PathVariable String value) {
    requireTenantEdit();
    service.clear(indicator, value);
  }

  private static void requireTenantEdit() {
    if (RequestDataScope.require().permissions().get("MDM.MASTER.EDIT")
        != RequestDataScope.Scope.TENANT) {
      throw new AccessDeniedException("Tenant permission is required");
    }
  }

  @ExceptionHandler(GlobalIndicators.Missing.class)
  ProblemDetail missing() {
    return problem(HttpStatus.NOT_FOUND, "NOT-FOUND", "Indicator or value is unavailable")
        .getBody();
  }

  @ExceptionHandler(GlobalIndicators.Immutable.class)
  ProblemDetail immutable() {
    return problem(HttpStatus.CONFLICT, "IMMUTABLE", "Only tenant display text can be changed")
        .getBody();
  }

  @ExceptionHandler(GlobalIndicators.InvalidLabel.class)
  ProblemDetail invalidLabel() {
    return problem(
            HttpStatus.BAD_REQUEST,
            "INVALID-LABEL",
            "Display text must contain 1 to 200 characters")
        .getBody();
  }

  private static <T> Page<T> page(List<T> values, String cursor, Function<T, String> code) {
    int start = 0;
    if (cursor != null) {
      while (start < values.size() && !code.apply(values.get(start)).equals(cursor)) start++;
      if (start == values.size()) {
        throw problem(HttpStatus.BAD_REQUEST, "INVALID-CURSOR", "Cursor does not identify an item");
      }
      start++;
    }
    int end = Math.min(start + PAGE_SIZE, values.size());
    return new Page<>(
        values.subList(start, end), end < values.size() ? code.apply(values.get(end - 1)) : null);
  }

  private static ErrorResponseException problem(HttpStatus status, String suffix, String detail) {
    var body = ProblemDetail.forStatusAndDetail(status, detail);
    body.setProperty("code", "MDM-INDICATOR-" + suffix);
    return new ErrorResponseException(status, body, null);
  }

  public record Page<T>(List<T> items, String nextCursor) {
    public Page {
      items = List.copyOf(items);
    }
  }
}
