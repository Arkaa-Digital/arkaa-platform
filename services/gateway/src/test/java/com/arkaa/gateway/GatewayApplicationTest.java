package com.arkaa.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.RequestDispatcher;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.client.ResourceAccessException;
import org.testcontainers.containers.GenericContainer;

class GatewayApplicationTest {
  private static final String TENANT = UUID.randomUUID().toString();
  private static final String TRACE = "00-1234567890abcdef1234567890abcdef-1234567890abcdef-01";

  @Test
  void routesFromConfigurationAndChecksSignedRequestContext() throws Exception {
    var backend = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    backend.createContext(
        "/sample",
        exchange -> {
          var headers = exchange.getRequestHeaders();
          var bytes =
              (headers.getFirst("X-Tenant-Id") + " " + headers.getFirst("traceparent"))
                  .getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, bytes.length);
          try (var out = exchange.getResponseBody()) {
            out.write(bytes);
          }
        });
    backend.start();
    try (var counters = new GenericContainer<>("valkey/valkey:8-alpine").withExposedPorts(6379)) {
      counters.start();
      try (var http = HttpClient.newHttpClient();
          var app =
              new SpringApplicationBuilder(GatewayApplication.class, Tokens.class)
                  .properties(
                      "server.port=0",
                      "spring.data.redis.host=" + counters.getHost(),
                      "spring.data.redis.port=" + counters.getMappedPort(6379),
                      "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1",
                      "spring.security.oauth2.resourceserver.jwt.audiences=sample",
                      "arkaa.gateway.tenant-hosts.[127.0.0.1]=" + TENANT,
                      "arkaa.gateway.tenant-requests-per-minute=10",
                      "arkaa.gateway.public-requests-per-minute=5",
                      "spring.cloud.gateway.server.webmvc.routes[0].id=sample",
                      "spring.cloud.gateway.server.webmvc.routes[0].uri=http://127.0.0.1:"
                          + backend.getAddress().getPort(),
                      "spring.cloud.gateway.server.webmvc.routes[0].predicates[0]=Path=/sample")
                  .run()) {
        int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
        var forwarded = request(http, port, "/sample", "valid");
        assertEquals(200, forwarded.statusCode(), forwarded.body());
        assertEquals(TENANT + " " + TRACE, forwarded.body());
        var denied = request(http, port, "/sample", "invalid");
        assertEquals(401, denied.statusCode());
        assertTrue(denied.body().contains("GATEWAY-TOKEN-INVALID"));
        assertEquals(404, request(http, port, "/absent", "valid").statusCode());
      }
    } finally {
      backend.stop(0);
    }
  }

  @Test
  void keepsLocalAndUpstreamErrorStatusesDistinct() throws Exception {
    for (int status : new int[] {500, 502, 504}) {
      var request = new MockHttpServletRequest();
      request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
      var response = new MockHttpServletResponse();
      new GatewayErrors().error(request, response);
      assertEquals(status, response.getStatus());
      assertEquals("application/problem+json", response.getContentType());
      assertTrue(response.getContentAsString().contains("GATEWAY-REQUEST-FAILED"));
    }
  }

  @Test
  void classifiesUpstreamTransportFailures() throws Exception {
    for (var entry :
        Map.of(
                502, new ConnectException("Unavailable"),
                504, new SocketTimeoutException("Timed out"))
            .entrySet()) {
      var request = new MockHttpServletRequest();
      request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
      request.setAttribute(
          RequestDispatcher.ERROR_EXCEPTION,
          new ResourceAccessException("Upstream request failed", entry.getValue()));
      var response = new MockHttpServletResponse();
      new GatewayErrors().error(request, response);
      assertEquals(entry.getKey().intValue(), response.getStatus());
      assertEquals("application/problem+json", response.getContentType());
    }
  }

  private static HttpResponse<String> request(HttpClient http, int port, String path, String token)
      throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token)
            .header("traceparent", TRACE)
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  static class Tokens {
    @Bean
    JwtDecoder decoder() {
      return value -> {
        if (!"valid".equals(value)) throw new BadJwtException("Invalid test token");
        return Jwt.withTokenValue(value).header("alg", "RS256").claim("tenant_id", TENANT).build();
      };
    }
  }
}
