package com.arkaa.platform.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class ServiceCredentialsTest {
  private static final String CLIENT = "arkaa-patient-service";
  private HttpServer server;
  private URI endpoint;
  private final AtomicInteger calls = new AtomicInteger();
  private final List<String> authorizations = new ArrayList<>();
  private final List<String> forms = new ArrayList<>();
  private volatile int status = 200;
  private volatile String answer = token("first", 300);
  private final MovableClock clock = new MovableClock(Instant.parse("2026-12-25T06:00:00Z"));

  private static String token(String value, long seconds) {
    return "{\"access_token\":\"%s\",\"token_type\":\"Bearer\",\"expires_in\":%d}"
        .formatted(value, seconds);
  }

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/realms/arkaa/protocol/openid-connect/token", this::issue);
    server.start();
    endpoint =
        URI.create(
            "http://127.0.0.1:%d/realms/arkaa/protocol/openid-connect/token"
                .formatted(server.getAddress().getPort()));
  }

  private void issue(HttpExchange exchange) throws IOException {
    calls.incrementAndGet();
    authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
    forms.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    var body = answer.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    exchange.getResponseBody().write(body);
    exchange.close();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private ServiceCredentials credentials(String secret) {
    return new ServiceCredentials(RestClient.create(), endpoint, CLIENT, () -> secret, clock);
  }

  @Test
  void asksForAClientCredentialsTokenWithTheClientSecret() {
    assertEquals(Optional.of("first"), credentials("s3cret").token());

    var basic = Base64.getEncoder().encodeToString((CLIENT + ":s3cret").getBytes());
    assertEquals(List.of("Basic " + basic), authorizations);
    assertEquals(List.of("grant_type=client_credentials"), forms);
  }

  @Test
  void formEncodesTheClientIdAndSecretBeforeBasicAuthentication() {
    assertEquals(Optional.of("first"), credentials("a+b%c d:e").token());

    var basic = Base64.getEncoder().encodeToString((CLIENT + ":a%2Bb%25c+d%3Ae").getBytes());
    assertEquals(List.of("Basic " + basic), authorizations);
  }

  @Test
  void reusesTheTokenUntilThirtySecondsBeforeExpiry() {
    var credentials = credentials("s3cret");
    assertEquals(Optional.of("first"), credentials.token());
    answer = token("second", 300);

    clock.advance(Duration.ofSeconds(269));
    assertEquals(Optional.of("first"), credentials.token());
    assertEquals(1, calls.get());

    clock.advance(Duration.ofSeconds(1));
    assertEquals(Optional.of("second"), credentials.token());
    assertEquals(2, calls.get());
  }

  @Test
  void neverReusesATokenLongerThanTheServiceTokenLifetime() {
    answer = token("long", 3600);
    var credentials = credentials("s3cret");
    assertEquals(Optional.of("long"), credentials.token());
    answer = token("renewed", 300);

    clock.advance(Duration.ofSeconds(270));
    assertEquals(Optional.of("renewed"), credentials.token());
  }

  @Test
  void anyFailureGivesNoTokenAndDropsTheCachedOne() {
    var credentials = credentials("s3cret");
    assertEquals(Optional.of("first"), credentials.token());
    clock.advance(Duration.ofSeconds(270));

    status = 401;
    answer = "{\"error\":\"unauthorized_client\"}";
    assertEquals(Optional.empty(), credentials.token());

    status = 200;
    answer = token("recovered", 300);
    assertEquals(Optional.of("recovered"), credentials.token());
  }

  @Test
  void refusesMalformedOrTooShortTokens() {
    for (var body :
        List.of(
            "{}",
            "not json",
            "{\"access_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}",
            "{\"access_token\":\"t\",\"token_type\":\"DPoP\",\"expires_in\":300}",
            "{\"access_token\":\"t\",\"token_type\":\"Bearer\",\"expires_in\":\"300\"}",
            "{\"access_token\":\"t\",\"token_type\":\"Bearer\"}",
            token("short", 30))) {
      answer = body;
      assertEquals(Optional.empty(), credentials("s3cret").token(), body);
    }
  }

  @Test
  void noSecretMeansNoCallAndNoToken() {
    assertEquals(Optional.empty(), credentials("").token());
    assertEquals(Optional.empty(), credentials(null).token());
    assertEquals(0, calls.get());
  }

  @Test
  void unreachableProviderGivesNoToken() {
    server.stop(0);
    assertEquals(Optional.empty(), credentials("s3cret").token());
  }

  @Test
  void requiresATrustedHttpsEndpointAndAServiceClientId() {
    for (var address :
        List.of(
            "http://idp.example/token",
            "https://user@idp.example/token",
            "https://idp.example/token?x=1",
            "https://idp.example/token#f",
            "file:///token")) {
      assertThrows(
          IllegalArgumentException.class,
          () -> new ServiceCredentials(URI.create(address), CLIENT, () -> "s"),
          address);
    }
    assertThrows(
        IllegalArgumentException.class, () -> new ServiceCredentials(null, CLIENT, () -> "s"));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ServiceCredentials(URI.create("https://idp.example/token"), "Bad Id", () -> "s"));
    assertTrue(
        new ServiceCredentials(URI.create("https://idp.example/token"), CLIENT, () -> "")
            .token()
            .isEmpty());
  }

  private static final class MovableClock extends Clock {
    private Instant now;

    MovableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration step) {
      now = now.plus(step);
    }

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
