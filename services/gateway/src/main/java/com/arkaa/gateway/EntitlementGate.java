package com.arkaa.gateway;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.PathContainer;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

final class EntitlementGate extends OncePerRequestFilter {
  private final List<ProtectedRoute> modules;
  private final AccessLookup access;

  EntitlementGate(Map<String, String> modules, AccessLookup access) {
    modules.forEach((path, code) -> {
      if (!path.matches("/api(?:/[a-z0-9-]+)+") || !code.matches("[A-Z][A-Z0-9]{1,19}")) {
        throw new IllegalArgumentException("Invalid route entitlement mapping");
      }
    });
    this.modules =
        Map.copyOf(modules).entrySet().stream()
            .sorted(
                Comparator.comparingInt(
                        (Map.Entry<String, String> entry) -> entry.getKey().length())
                    .reversed())
            .map(entry ->
                new ProtectedRoute(
                    PathPatternParser.defaultInstance.parse(entry.getKey() + "/**"),
                    entry.getValue()))
            .toList();
    this.access = Objects.requireNonNull(access);
  }

  enum Decision {
    ALLOW,
    DENY,
    UNAVAILABLE
  }

  private record ProtectedRoute(PathPattern path, String module) {}

  @FunctionalInterface
  interface AccessLookup {
    String access(String module, String token);
  }

  Decision check(String path, String method, String token) {
    var parsed = PathContainer.parsePath(path);
    var route = modules.stream().filter(entry -> entry.path().matches(parsed)).findFirst();
    if (route.isEmpty()) {
      return Decision.ALLOW;
    }
    if (token == null) {
      return Decision.DENY;
    }
    return switch (access.access(route.orElseThrow().module(), token)) {
      case "READ_WRITE" -> Decision.ALLOW;
      case "READ_ONLY" ->
          method.equals("GET") || method.equals("HEAD") ? Decision.ALLOW : Decision.DENY;
      case "DENIED" -> Decision.DENY;
      case null, default -> Decision.UNAVAILABLE;
    };
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var principal = SecurityContextHolder.getContext().getAuthentication();
    String token =
        principal instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()
            ? jwt.getToken().getTokenValue()
            : null;
    switch (check(
        request.getRequestURI().substring(request.getContextPath().length()),
        request.getMethod(),
        token)) {
      case ALLOW -> chain.doFilter(request, response);
      case DENY ->
          GatewayFilter.problem(request, response, HttpStatus.FORBIDDEN, "MODULE-NOT-LICENSED");
      case UNAVAILABLE ->
          GatewayFilter.problem(
              request, response, HttpStatus.SERVICE_UNAVAILABLE, "ENTITLEMENT-UNAVAILABLE");
    }
  }
}
