package com.arkaa.workflow.adapter.out.connector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.workflow.application.PipelineRunStore.Scope;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class WorkflowFileClientTest {
  private final UUID run = UUID.randomUUID();
  private final Scope scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private final TenantFileExportAdapter.Request request =
      new TenantFileExportAdapter.Request(
          scope, run, 2, "fixture-retry", "[{\"name\":\"Example\"}]");

  @Test
  void store_usesTheWorkerCredentialAndFixedOperationPath() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var file = UUID.randomUUID();
    var observed = new AtomicReference<String>();
    server.createContext(
        "/api/file/v1/workflow-exports/" + run + "/2",
        exchange -> {
          try (exchange) {
            observed.set(
                exchange.getRequestMethod()
                    + " "
                    + exchange.getRequestHeaders().getFirst("Authorization")
                    + " "
                    + exchange.getRequestHeaders().getFirst("X-Tenant-Id")
                    + " "
                    + exchange.getRequestHeaders().getFirst("X-Facility-Id")
                    + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var response = ("{\"fileId\":\"" + file + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
          }
        });
    server.start();
    try {
      var rest = RestClient.create("http://127.0.0.1:" + server.getAddress().getPort());
      var client =
          new WorkflowFileClient(
              rest,
              (s, r, step) -> {
                assertEquals(scope, s);
                assertEquals(run, r);
                assertEquals(2, step);
                return Optional.of("fixture-worker");
              });
      assertEquals(file, client.store(request));
      assertEquals(
          "PUT Bearer fixture-worker "
              + scope.tenantId()
              + " "
              + scope.facilityId()
              + " "
              + request.payload(),
          observed.get());
    } finally {
      server.stop(0);
    }
  }

  @Test
  void store_withoutSignedWorkerScopeFailsBeforeSending() {
    var client = new WorkflowFileClient(RestClient.create(), (s, r, step) -> Optional.empty());
    assertThrows(SecurityException.class, () -> client.store(request));
  }

  @Test
  void client_refusesAnUnencryptedProductionEndpoint() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new WorkflowFileClient(
                java.net.URI.create("http://file.example"), (s, r, step) -> Optional.empty()));
  }
}
