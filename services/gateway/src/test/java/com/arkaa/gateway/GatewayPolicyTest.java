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
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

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
          assertEquals("gateway:verification:192.0.2.20", key);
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
    assertEquals("application/problem+json", problem.getContentType());
  }

  @Test
  void invalidOrRepeatedTraceParentIsReplaced() throws Exception {
    authenticate(TENANT);
    for (var values :
        java.util.List.of(java.util.List.of("invalid"), java.util.List.of(TRACE, TRACE))) {
      var request = request("/api/records", "shared.test", "192.0.2.10");
      values.forEach(value -> request.addHeader("traceparent", value));
      request.addHeader("tracestate", "example=sample");
      var trace = exchange(request, key -> 1L).getHeader("traceparent");
      assertTrue(trace.matches("00-[a-f0-9]{32}-[a-f0-9]{16}-00"));
      assertEquals(trace, forwarded.get().getHeader("traceparent"));
      assertEquals(null, forwarded.get().getHeader("tracestate"));
    }
  }

  @Test
  void protectedCountersAreIndependentAndClientTenantMustMatch() throws Exception {
    var counts = new java.util.HashMap<String, Long>();
    GatewayFilter.Counter counter = key -> counts.merge(key, 1L, Long::sum);
    var request = request("/api/records", "shared.test", "192.0.2.10");
    authenticate(TENANT);
    for (int i = 0; i < 3; i++) {
      assertEquals(200, exchange(request, counter).getStatus());
    }
    assertEquals(429, exchange(request, counter).getStatus());
    UUID other = UUID.randomUUID();
    authenticate(other);
    assertEquals(200, exchange(request, counter).getStatus());
    request.addHeader("X-Tenant-Id", TENANT.toString());
    assertEquals(403, exchange(request, counter).getStatus());
    assertEquals(Map.of("gateway:tenant:" + TENANT, 4L, "gateway:tenant:" + other, 1L), counts);
  }

  @Test
  void publicVerificationChecksSocketAddressIngressAndHost() throws Exception {
    String path = "/api/document/v1/verifications/abcdefghijklmnopqrst";
    var direct = request(path, "example.test", "192.0.2.10");
    direct.addHeader("X-Forwarded-For", "192.0.2.20");
    assertEquals(
        429,
        exchange(
                direct,
                key -> {
                  assertEquals("gateway:verification:192.0.2.10", key);
                  return 2L;
                })
            .getStatus());
    var ingress = request(path, "example.test", "127.0.0.1");
    ingress.addHeader("X-Forwarded-Host", "example.test");
    assertEquals(400, exchange(ingress, key -> 1L).getStatus());
    ingress.addHeader("X-Forwarded-For", "192.0.2.10,192.0.2.20");
    assertEquals(400, exchange(ingress, key -> 1L).getStatus());
    assertEquals(403, exchange(request(path, "shared.test", "192.0.2.10"), key -> 1L).getStatus());
  }

  @Test
  void distributedCounterSharesIncrementsAndSetsAnExpiry() {
    try (var store =
        new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
            .withExposedPorts(6379)) {
      store.start();
      var connection = new LettuceConnectionFactory(store.getHost(), store.getMappedPort(6379));
      connection.afterPropertiesSet();
      try {
        var first = new StringRedisTemplate(connection);
        var second = new StringRedisTemplate(connection);
        assertEquals(1L, GatewayApplication.counter(first).increment("example:one"));
        assertEquals(2L, GatewayApplication.counter(second).increment("example:one"));
        assertEquals(1L, GatewayApplication.counter(second).increment("example:two"));
        var ttl = first.getExpire("example:one");
        assertTrue(ttl > 0 && ttl <= 60);
      } finally {
        connection.destroy();
      }
    }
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
