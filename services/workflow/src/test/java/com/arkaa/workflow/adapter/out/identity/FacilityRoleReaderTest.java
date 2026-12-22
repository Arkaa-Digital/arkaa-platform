package com.arkaa.workflow.adapter.out.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class FacilityRoleReaderTest {
  @Test
  void confirmed_forwardedSession_returnsOnlyTheDirectoryRoles() throws Exception {
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var observed = new AtomicReference<List<String>>();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/api/auth/v1/me/roles",
        exchange -> {
          try (exchange) {
            var headers = exchange.getRequestHeaders();
            observed.set(
                List.of(
                    headers.getFirst("Authorization"), headers.getFirst("X-Facility-Token"),
                    headers.getFirst("X-Tenant-Id"), headers.getFirst("X-Facility-Id")));
            var body = "[\"SUPERVISOR\"]".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
    try {
      var reader = new FacilityRoleReader(address(server));
      assertEquals(
          Optional.of(Set.of("SUPERVISOR")),
          reader.confirmed(tenant, facility, "example-access", "example-selection"));
      assertEquals(
          List.of(
              "Bearer example-access", "example-selection", tenant.toString(), facility.toString()),
          observed.get());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void confirmed_directoryDeniesSession_returnsUnconfirmed() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/api/auth/v1/me/roles",
        exchange -> {
          try (exchange) {
            exchange.sendResponseHeaders(403, -1);
          }
        });
    server.start();
    try {
      var reader = new FacilityRoleReader(address(server));
      assertEquals(
          Optional.empty(),
          reader.confirmed(
              UUID.randomUUID(), UUID.randomUUID(), "example-access", "example-selection"));
    } finally {
      server.stop(0);
    }
  }

  private static URI address(HttpServer server) {
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
  }
}
