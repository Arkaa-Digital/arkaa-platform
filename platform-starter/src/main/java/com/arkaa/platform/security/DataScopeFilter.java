package com.arkaa.platform.security;

import com.arkaa.platform.persistence.PersistenceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

final class DataScopeFilter extends OncePerRequestFilter {
  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (!(authentication instanceof JwtAuthenticationToken jwt)) {
      chain.doFilter(request, response);
      return;
    }
    var scope = KeycloakClaims.read(jwt.getToken());
    checkHeader(request, "X-Tenant-Id", scope.tenant().tenantId());
    checkHeader(request, "X-Facility-Id", scope.facility().facilityId());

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
