package com.arkaa.platform.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class ExportIdCheckTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID EXPORT = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();
  private HttpServer server;
  private int status;
  private final List<String> seen = new ArrayList<>();

  @BeforeEach
  void start() throws IOException {
    status = 204;
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          seen.add(
              exchange.getRequestMethod()
                  + " "
                  + exchange.getRequestURI().getPath()
                  + " "
                  + exchange.getRequestHeaders().getFirst("Authorization")
                  + " "
                  + exchange.getRequestHeaders().getFirst("X-Tenant-Id")
                  + " "
                  + exchange.getRequestHeaders().getFirst("X-Facility-Id")
                  + " "
                  + body);
          exchange.sendResponseHeaders(status, -1);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private ExportIdCheck check(Optional<String> token) {
    var address = "http://127.0.0.1:" + server.getAddress().getPort();
    return new ExportIdCheck(RestClient.builder().baseUrl(address).build(), () -> token);
  }

  @Test
  void asksTheAuditServiceWithAServiceCredentialForTheCallersTenant() {
    assertTrue(check(Optional.of("svc")).permits(TENANT, FACILITY, EXPORT, USER, "PATIENT"));
    assertEquals(
        List.of(
            "POST /api/v1/audit/exports/"
                + EXPORT
                + "/check Bearer svc "
                + TENANT
                + " "
                + FACILITY
                + " {\"userId\":\""
                + USER
                + "\",\"entityType\":\"PATIENT\"}"),
        seen);
  }

  @Test
  void refusesWhenTheAuditServiceRefuses() {
    status = 403;
    assertFalse(check(Optional.of("svc")).permits(TENANT, FACILITY, EXPORT, USER, "PATIENT"));
  }

  @Test
  void failsClosedWhenTheAuditServiceFailsOrAnswersSomethingElse() {
    status = 500;
    assertFalse(check(Optional.of("svc")).permits(TENANT, FACILITY, EXPORT, USER, "PATIENT"));
    status = 200;
    assertFalse(check(Optional.of("svc")).permits(TENANT, FACILITY, EXPORT, USER, "PATIENT"));
    var unreachable =
        new ExportIdCheck(
            RestClient.builder().baseUrl("http://127.0.0.1:1").build(), () -> Optional.of("svc"));
    assertFalse(unreachable.permits(TENANT, FACILITY, EXPORT, USER, "PATIENT"));
  }

  @Test
  void failsClosedWithoutAServiceCredential() {
    assertFalse(check(Optional.empty()).permits(TENANT, FACILITY, EXPORT, USER, "PATIENT"));
    assertFalse(check(Optional.of(" ")).permits(TENANT, FACILITY, EXPORT, USER, "PATIENT"));
    assertTrue(seen.isEmpty());
  }

  @Test
  void refusesIncompleteRequestsWithoutCallingTheAuditService() {
    var check = check(Optional.of("svc"));
    assertFalse(check.permits(null, FACILITY, EXPORT, USER, "PATIENT"));
    assertFalse(check.permits(TENANT, null, EXPORT, USER, "PATIENT"));
    assertFalse(check.permits(TENANT, FACILITY, null, USER, "PATIENT"));
    assertFalse(check.permits(TENANT, FACILITY, EXPORT, null, "PATIENT"));
    assertFalse(check.permits(TENANT, FACILITY, EXPORT, USER, " "));
    assertTrue(seen.isEmpty());
  }

  @Test
  void acceptsOnlyATrustedHttpsAuditAddress() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new ExportIdCheck(URI.create("http://audit.internal"), Optional::empty, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ExportIdCheck(URI.create("https://u:p@audit.internal"), Optional::empty, null));
  }

  @Test
  void readsOnlyAWellFormedExportIdHeader() {
    assertEquals(Optional.of(EXPORT), ExportIdCheck.header(EXPORT.toString()));
    assertEquals(Optional.empty(), ExportIdCheck.header(null));
    assertThrows(IllegalArgumentException.class, () -> ExportIdCheck.header("not-a-uuid"));
    assertThrows(IllegalArgumentException.class, () -> ExportIdCheck.header(""));
  }
}
