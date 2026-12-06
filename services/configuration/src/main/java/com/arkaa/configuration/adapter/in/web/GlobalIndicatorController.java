package com.arkaa.configuration.adapter.in.web;

import com.arkaa.configuration.application.GlobalIndicatorCatalog;
import com.arkaa.configuration.application.GlobalIndicatorCatalog.Indicator;
import com.arkaa.configuration.application.GlobalIndicatorLookup.Option;
import java.util.List;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.DeleteMapping;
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
@PreAuthorize(
    "T(com.arkaa.configuration.adapter.in.web.GlobalIndicatorController).isTenantAdmin(authentication)")
@Transactional(readOnly = true)
public class GlobalIndicatorController {
  private static final String LABEL = "/{indicator}/values/{value}/label";
  private static final int PAGE_SIZE = 200;
  private final GlobalIndicatorCatalog store;

  GlobalIndicatorController(GlobalIndicatorCatalog store) {
    this.store = store;
  }

  @GetMapping
  public Page<Indicator> list(
      @RequestParam String module, @RequestParam(required = false) String cursor) {
    return page(store.indicators(module), cursor, Indicator::code);
  }

  @GetMapping("/{indicator}/values")
  public Page<Option> values(
      @PathVariable String indicator, @RequestParam(required = false) String cursor) {
    if (!store.indicatorExists(indicator)) throw missing();
    return page(store.lookup(indicator), cursor, Option::code);
  }

  @PutMapping(LABEL)
  @Transactional
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void override(
      @PathVariable String indicator, @PathVariable String value, @RequestBody JsonNode input) {
    if (input.isObject()
        && input.propertyNames().stream().anyMatch(name -> !name.equals("label"))) {
      throw problem(HttpStatus.CONFLICT, "IMMUTABLE", "Only tenant display text can be changed");
    }
    var label = input.path("label");
    if (!label.isString() || label.asString().isBlank() || label.asString().length() > 200) {
      throw problem(
          HttpStatus.BAD_REQUEST, "INVALID-LABEL", "Display text must contain 1 to 200 characters");
    }
    if (!store.overrideLabel(indicator, value, label.asString())) throw missing();
  }

  @DeleteMapping(LABEL)
  @Transactional
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void clear(@PathVariable String indicator, @PathVariable String value) {
    if (store.lookup(indicator).stream().noneMatch(option -> option.code().equals(value))) {
      throw missing();
    }
    store.clearLabel(indicator, value);
  }

  public static boolean isTenantAdmin(Authentication authentication) {
    return authentication instanceof JwtAuthenticationToken jwt
        && jwt.getToken().getClaims().get("realm_access") instanceof java.util.Map<?, ?> realm
        && realm.get("roles") instanceof java.util.Collection<?> roles
        && roles.contains("tenant-admin");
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

  private static ErrorResponseException missing() {
    return problem(HttpStatus.NOT_FOUND, "NOT-FOUND", "Indicator or value is unavailable");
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
