package com.arkaa.platform.security;

import com.arkaa.platform.persistence.PersistenceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.TreeSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

final class DataScopeFilter extends OncePerRequestFilter {
  private static final Logger AUDIT = LoggerFactory.getLogger("arkaa.audit.service-call");

  private final ServiceClientAllowList serviceClients;

  DataScopeFilter(ServiceClientAllowList serviceClients) {
    this.serviceClients = serviceClients;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (!(authentication instanceof JwtAuthenticationToken jwt)) {
      chain.doFilter(request, response);
      return;
    }
    if (ServiceTokens.isServiceToken(jwt.getToken())) {
      serviceCall(request, response, chain, jwt);
      return;
    }
    var scope = KeycloakClaims.read(jwt.getToken());
    checkHeader(request, "X-Tenant-Id", scope.tenant().tenantId());
    checkHeader(request, "X-Facility-Id", scope.facility().facilityId());
    within(scope, request, response, chain);
  }

  /**
   * A service call works under the tenant and facility its headers name, with only the operations
   * allow-listed for its client, and every call is audited (CORE-045).
   */
  private void serviceCall(
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain chain,
      JwtAuthenticationToken jwt)
      throws ServletException, IOException {
    var scope =
        ServiceTokens.scope(
            jwt.getToken(),
            single(request, "X-Tenant-Id"),
            single(request, "X-Facility-Id"),
            serviceClients);
    String client = ServiceTokens.client(jwt.getToken());
    var completed = false;
    try {
      ScopedValue.where(ServiceCaller.CURRENT, client)
          .call(() -> {
            within(scope, request, response, chain);
            return null;
          });
      completed = true;
    } catch (IOException | ServletException | RuntimeException failure) {
      throw failure;
    } catch (Exception failure) {
      throw new ServletException(failure);
    } finally {
      AUDIT.info(
          entry(
              client,
              scope,
              request.getMethod(),
              request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE),
              completed ? String.valueOf(response.getStatus()) : "error",
              Instant.now()));
    }
  }

  /**
   * The audit entry of a service call: client, tenant, facility, the client's allow-listed
   * operations, the matched route pattern (never the request path, so no patient or record value is
   * written), the response status ({@code error} when the call threw before a status was set) and
   * the time.
   */
  static String entry(
      String client,
      RequestDataScope scope,
      String method,
      Object pattern,
      String status,
      Instant at) {
    return "service call client="
        + client
        + " tenant="
        + scope.tenant().tenantId()
        + " facility="
        + scope.facility().facilityId()
        + " operations="
        + new TreeSet<>(scope.permissions().keySet())
        + " route="
        + method
        + " "
        + (pattern == null ? "(no route)" : pattern.toString())
        + " status="
        + status
        + " at="
        + at;
  }

  private static String single(HttpServletRequest request, String name) {
    var values = request.getHeaders(name);
    if (!values.hasMoreElements()) {
      return null;
    }
    var value = values.nextElement();
    return values.hasMoreElements() ? null : value;
  }

  private static void within(
      RequestDataScope scope,
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain chain)
      throws ServletException, IOException {
    try {
      ScopedValue.where(RequestDataScope.CURRENT, scope)
          .call(() ->
              PersistenceContext.call(
                  scope.tenant(),
                  scope.actorId(),
                  () -> {
                    chain.doFilter(request, response);
                    return null;
                  }));
    } catch (IOException | ServletException | RuntimeException failure) {
      throw failure;
    } catch (Exception failure) {
      throw new ServletException(failure);
    }
  }

  private static void checkHeader(HttpServletRequest request, String name, UUID claim) {
    var values = request.getHeaders(name);
    if (!values.hasMoreElements()
        || !claim.toString().equalsIgnoreCase(values.nextElement())
        || values.hasMoreElements()) {
      throw new AccessDeniedException("Request context does not match the access token");
    }
  }
}
