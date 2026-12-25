package com.arkaa.platform.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.arkaa.platform.persistence.PersistenceContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class KeycloakSecurityTest {
  private static final String TENANT = "00000000-0000-4000-8000-000000000001";
  private static final String FACILITY = "00000000-0000-4000-8000-000000000002";
  private static final String OWNER = "00000000-0000-4000-8000-000000000003";

  @Container
  static final GenericContainer<?> KEYCLOAK =
      new GenericContainer<>("quay.io/keycloak/keycloak:26.4.7")
          .withExposedPorts(8080)
          .withCopyFileToContainer(
              MountableFile.forClasspathResource("keycloak/arkaa-test-realm.json"),
              "/opt/keycloak/data/import/arkaa-test-realm.json")
          .withCommand("start-dev", "--import-realm")
          .waitingFor(
              Wait.forHttp("/realms/arkaa-test/.well-known/openid-configuration")
                  .withStartupTimeout(Duration.ofMinutes(2)));

  @Test
  void rejectsInvalidTokensAndOutOfScopeRequestsBeforeServingData() throws Exception {
    String issuer =
        "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080) + "/realms/arkaa-test";
    try (var http = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(TestApp.class)
                .properties(
                    "server.port=0",
                    "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
                        + "org.springframework.modulith.events.jdbc.JdbcEventPublicationAutoConfiguration,"
                        + "org.springframework.modulith.events.config.EventPublicationAutoConfiguration",
                    "spring.modulith.events.jdbc.schema-initialization.enabled=false",
                    "spring.security.oauth2.resourceserver.jwt.issuer-uri=" + issuer,
                    "arkaa.security.audience=arkaa-platform",
                    "arkaa.security.service-clients.arkaa-patient-service=DEMO.ITEM.GENERATE")
                .run()) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String reader = token(http, issuer, "test-cli", "reader");
      String unprivileged = token(http, issuer, "test-cli", "unprivileged");
      String wrongAudience = token(http, issuer, "outside-cli", "reader");

      assertEquals(401, request(http, port, null, TENANT, FACILITY, OWNER).statusCode());
      assertEquals(401, request(http, port, "invalid-token", TENANT, FACILITY, OWNER).statusCode());
      assertEquals(401, request(http, port, wrongAudience, TENANT, FACILITY, OWNER).statusCode());
      assertEquals(403, request(http, port, unprivileged, TENANT, FACILITY, OWNER).statusCode());
      assertEquals(403, request(http, port, reader, OWNER, FACILITY, OWNER).statusCode());
      assertEquals(403, request(http, port, reader, TENANT, OWNER, OWNER).statusCode());
      assertEquals(403, request(http, port, reader, TENANT, FACILITY, FACILITY).statusCode());
      var allowed = request(http, port, reader, TENANT, FACILITY, OWNER);
      assertEquals(200, allowed.statusCode());
      assertEquals(TENANT + "/" + FACILITY + "/" + OWNER, allowed.body());

      String patientService = serviceToken(http, issuer, "arkaa-patient-service");
      String otherService = serviceToken(http, issuer, "arkaa-billing-service");
      String outsideAudience = serviceToken(http, issuer, "arkaa-outside-service");
      var audit = new ListAppender<ILoggingEvent>();
      audit.start();
      var auditLog = (Logger) LoggerFactory.getLogger("arkaa.audit.service-call");
      auditLog.addAppender(audit);
      HttpResponse<String> generated;
      String entry;
      try {
        generated = generate(http, port, patientService, TENANT, FACILITY);
        // The entry is written after the chain returns, which can be after the response arrives.
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (auditEntries(audit) == 0 && System.nanoTime() < deadline) {
          Thread.sleep(20);
        }
        assertFalse(auditEntries(audit) == 0, "No audit entry for the service call");
        synchronized (audit) {
          entry = audit.list.getLast().getFormattedMessage();
        }
      } finally {
        auditLog.detachAppender(audit);
      }
      assertTrue(entry.contains("client=arkaa-patient-service tenant=" + TENANT), entry);
      assertTrue(entry.contains("facility=" + FACILITY), entry);
      assertTrue(entry.contains("operations=[DEMO.ITEM.GENERATE]"), entry);
      assertTrue(entry.contains("route=POST /test/generate status=200 at="), entry);
      assertEquals(200, generated.statusCode());
      assertEquals(TENANT + "/" + FACILITY + "/arkaa-patient-service", generated.body());
      assertEquals(403, generate(http, port, otherService, TENANT, FACILITY).statusCode());
      assertEquals(401, generate(http, port, outsideAudience, TENANT, FACILITY).statusCode());
      assertEquals(403, generate(http, port, reader, TENANT, FACILITY).statusCode());
      assertEquals(403, generate(http, port, patientService, null, FACILITY).statusCode());
      assertEquals(403, request(http, port, patientService, TENANT, FACILITY, OWNER).statusCode());
    }
  }

  private static String token(HttpClient http, String issuer, String client, String user)
      throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create(issuer + "/protocol/openid-connect/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    "grant_type=password&client_id="
                        + client
                        + "&username="
                        + user
                        + "&password=synthetic-test-password"))
            .build();
    var response = http.send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), "Keycloak token request failed");
    return JsonMapper.builder().build().readTree(response.body()).get("access_token").asText();
  }

  /** Appenders add under their own lock, so the list is read under it too. */
  private static int auditEntries(ListAppender<ILoggingEvent> audit) {
    synchronized (audit) {
      return audit.list.size();
    }
  }

  private static String serviceToken(HttpClient http, String issuer, String client)
      throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create(issuer + "/protocol/openid-connect/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    "grant_type=client_credentials&client_id="
                        + client
                        + "&client_secret=synthetic-service-secret"))
            .build();
    var response = http.send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), "Keycloak service token request failed");
    return JsonMapper.builder().build().readTree(response.body()).get("access_token").asText();
  }

  private static HttpResponse<String> generate(
      HttpClient http, int port, String token, String tenant, String facility) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/test/generate"))
            .header("Authorization", "Bearer " + token)
            .header("X-Facility-Id", facility)
            .POST(HttpRequest.BodyPublishers.noBody());
    if (tenant != null) {
      request.header("X-Tenant-Id", tenant);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static HttpResponse<String> request(
      HttpClient http, int port, String token, String tenant, String facility, String owner)
      throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/test/item?owner=" + owner))
            .header("X-Tenant-Id", tenant)
            .header("X-Facility-Id", facility)
            .GET();
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @Import({ResourceServerConfiguration.class, DemoController.class})
  static class TestApp {}

  @RestController
  static class DemoController {
    @GetMapping("/test/item")
    @RequiresPermission("DEMO.ITEM.VIEW")
    public String item(@RequestParam UUID owner) {
      var scope = RequestDataScope.require();
      scope.requireAccess(
          "DEMO.ITEM.VIEW", UUID.fromString(TENANT), UUID.fromString(FACILITY), null, owner);
      var persistence = PersistenceContext.require();
      return persistence.tenant().tenantId()
          + "/"
          + scope.facility().facilityId()
          + "/"
          + persistence.actorId();
    }

    @PostMapping("/test/generate")
    @RequiresPermission("DEMO.ITEM.GENERATE")
    public String generate() {
      var scope = RequestDataScope.require();
      return PersistenceContext.require().tenant().tenantId()
          + "/"
          + scope.facility().facilityId()
          + "/"
          + ServiceCaller.current().orElseThrow();
    }
  }
}
