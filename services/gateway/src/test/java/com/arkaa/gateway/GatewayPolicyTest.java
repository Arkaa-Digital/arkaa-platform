package com.arkaa.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class GatewayPolicyTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final String TRACE = "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01";
  private static final GatewaySettings SETTINGS =
      new GatewaySettings(
          Map.of("example.test", TENANT), Set.of("shared.test"), Set.of("127.0.0.1"), 3, 1);
  private final AtomicReference<HttpServletRequest> forwarded = new AtomicReference<>();

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void signedTenantMustMatchTheKnownHostAndTheTraceIsPreserved() throws Exception {
    var request = request("/api/records", "example.test", "192.0.2.10");
    request.addHeader("traceparent", TRACE);
    authenticate(UUID.randomUUID());
    assertEquals(403, exchange(request, key -> 1L).getStatus());
    authenticate(TENANT);
    var accepted = exchange(request, key -> 1L);
    assertEquals(200, accepted.getStatus());
    assertEquals(TRACE, forwarded.get().getHeader("traceparent"));
    assertEquals(TRACE, accepted.getHeader("traceparent"));
    assertEquals(TENANT.toString(), forwarded.get().getHeader("X-Tenant-Id"));
  }

  @Test
  void sharedHostRequiresAValidatedToken() throws Exception {
    var request = request("/api/records", "shared.test", "192.0.2.10");
    assertEquals(401, exchange(request, key -> 1L).getStatus());
    authenticate(TENANT);
    assertEquals(200, exchange(request, key -> 1L).getStatus());
    assertEquals(TENANT.toString(), forwarded.get().getHeader("X-Tenant-Id"));
  }

  @Test
  void publicVerificationUsesTrustedClientAddressAndReturnsProblemWhenLimited() throws Exception {
    var request =
        request("/api/document/v1/verifications/abcdefghijklmnopqrst", "shared.test", "127.0.0.1");
    request.addHeader("X-Forwarded-Host", "example.test");
    request.addHeader("X-Forwarded-For", "192.0.2.20");
    var counter = new AtomicInteger();
    GatewayFilter.Counter counts =
        key -> {
          assertTrue(key.endsWith("192.0.2.20"));
          return (long) counter.incrementAndGet();
        };
    assertEquals(200, exchange(request, counts).getStatus());
    assertEquals(null, forwarded.get().getHeader("X-Forwarded-For"));
    var limited = exchange(request, counts);
    assertEquals(429, limited.getStatus());
    assertTrue(limited.getContentType().startsWith("application/problem+json"));
    assertNotNull(limited.getHeader("traceparent"));
  }

  @Test
  void rejectsUnknownHostAndFailsClosedWhenCountersAreUnavailable() throws Exception {
    var unknown = request("/api/records", "unknown.test", "192.0.2.10");
    unknown.addHeader("X-Forwarded-Host", "example.test");
    authenticate(TENANT);
    assertEquals(403, exchange(unknown, key -> 1L).getStatus());
    var request = request("/api/records", "example.test", "192.0.2.10");
    var problem =
        exchange(
            request,
            key -> {
              throw new DataAccessResourceFailureException("Counter unavailable");
            });
    assertEquals(503, problem.getStatus());
  }

  private MockHttpServletResponse exchange(
      MockHttpServletRequest request, GatewayFilter.Counter counter) throws Exception {
    var response = new MockHttpServletResponse();
    new GatewayFilter(SETTINGS, counter)
        .doFilter(
            request, response, (received, result) -> forwarded.set((HttpServletRequest) received));
    return response;
  }

  private static void authenticate(UUID tenant) {
    var token =
        Jwt.withTokenValue("synthetic")
            .header("alg", "RS256")
            .claim("tenant_id", tenant.toString())
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(new JwtAuthenticationToken(token, java.util.List.of()));
  }

  private static MockHttpServletRequest request(String path, String host, String address) {
    var request = new MockHttpServletRequest("GET", path);
    request.setServerName(host);
    request.setRemoteAddr(address);
    return request;
  }
}
