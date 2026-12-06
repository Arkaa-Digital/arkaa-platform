package com.arkaa.platform.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.arkaa.platform.persistence.PersistenceContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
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
                    "arkaa.security.audience=arkaa-platform")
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
  }
}
