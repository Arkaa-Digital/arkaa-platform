package com.arkaa.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import com.arkaa.workflow.adapter.in.web.PipelineController;
import com.arkaa.workflow.adapter.out.persistence.ConnectorAllowList;
import com.arkaa.workflow.adapter.out.persistence.PipelineStore;
import com.arkaa.workflow.application.PipelineDefinition;
import com.arkaa.workflow.application.PipelineRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class PipelinePersistenceTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final PGSimpleDataSource SOURCE = new PGSimpleDataSource();
  private static final UUID HTTP_TENANT = UUID.randomUUID();
  private static final UUID HTTP_FOREIGN = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final JsonMapper JSON = new JsonMapper();

  @BeforeAll
  static void migrate() {
    SOURCE.setURL(DATABASE.getJdbcUrl());
    SOURCE.setUser(DATABASE.getUsername());
    SOURCE.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(SOURCE, "workflowservice");
    var admin = new JdbcTemplate(SOURCE);
    admin.execute("create role workflow_runtime login password 'synthetic'");
    admin.execute("grant select on workflowservice.connector_allowlist to workflow_runtime");
    admin.execute("grant usage on schema workflowservice to workflow_runtime");
    admin.execute(
        "grant select, insert, update on workflowservice.workflow_definition to workflow_runtime");
    admin.execute("grant select, insert on workflowservice.workflow_version to workflow_runtime");
  }

  @Test
  void uploadsImmutableVersionsPublishesOnlyAsTenantAdminAndIsolatesTenants() throws Exception {
    UUID tenant = UUID.randomUUID();
    UUID foreign = UUID.randomUUID();
    var original =
        JSON.readTree(
            """
            {"schemaVersion":1,"code":"example","steps":[{"kind":"source","connector":"demo"},
              {"kind":"write","connector":"demo"}]}
            """);
    var newer =
        JSON.readTree(
            """
            {"schemaVersion":1,"code":"example","steps":[{"kind":"source","connector":"demo"}]}
            """);
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      var admin = new JdbcTemplate(SOURCE);
      for (String kind : List.of("source", "write")) {
        admin.update(
            """
            insert into workflowservice.connector_allowlist
              (tenant_id, connector_code, step_kind, created_by, updated_by) values (?, 'demo', ?, ?, ?)
            """,
            tenant,
            kind,
            ACTOR,
            ACTOR);
      }
      var controller =
          new PipelineController(new PipelineStore(jdbc), new ConnectorAllowList(jdbc));
      setTenant(jdbc, tenant);
      PersistenceContext.run(
          new TenantContext(tenant),
          ACTOR,
          () -> {
            assertEquals(1, controller.upload(original, "upload-1").get("version"));
            assertEquals(2, controller.upload(newer, "upload-2").get("version"));
            assertEquals(1, controller.upload(original, "upload-1").get("version"));
            assertThrows(
                PipelineRepository.KeyReuse.class, () -> controller.upload(newer, "upload-1"));
            assertEquals(original, controller.get("example", 1));
            assertEquals(newer, controller.get("example", 2));
            var rows = List.<Map<String, Object>>of(Map.of("example", "synthetic"));
            assertEquals(
                rows,
                controller.dryRun(
                    "example", 1, new PipelineController.Samples(rows, Map.of()), "dry-run"));
            assertEquals(
                0,
                jdbc.queryForObject(
                    """
                    select count(*) from workflowservice.workflow_definition where published_version is not null
                    """,
                    Integer.class));
            var denied =
                assertThrows(
                    ResponseStatusException.class,
                    () ->
                        controller.publish(
                            "example",
                            1,
                            new PipelineController.Samples(rows, Map.of()),
                            "publish-1",
                            token("doctor")));
            assertEquals(HttpStatus.FORBIDDEN, denied.getStatusCode());
            controller.publish(
                "example",
                2,
                new PipelineController.Samples(rows, Map.of()),
                "publish-2",
                token("tenant-admin"));
            assertEquals(
                2,
                jdbc.queryForObject(
                    "select published_version from workflowservice.workflow_definition",
                    Integer.class));
            var invalid =
                assertThrows(
                    PipelineDefinition.Invalid.class,
                    () ->
                        controller.upload(
                            JSON.readTree("{\"steps\":[],\"unexpected\":true}"), "invalid"));
            assertEquals(
                HttpStatus.UNPROCESSABLE_ENTITY.value(), controller.invalid(invalid).getStatus());
            assertEquals(
                invalid.errors(), controller.invalid(invalid).getProperties().get("errors"));
            assertEquals(
                2,
                jdbc.queryForObject(
                    "select count(*) from workflowservice.workflow_version", Integer.class));
          });
      connection.commit();
      setTenant(jdbc, foreign);
      PersistenceContext.run(
          new TenantContext(foreign),
          ACTOR,
          () -> {
            var missing =
                assertThrows(ResponseStatusException.class, () -> controller.get("example", 1));
            assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
            assertThrows(
                PipelineDefinition.Invalid.class, () -> controller.upload(original, "foreign"));
            assertEquals(
                0,
                jdbc.queryForObject(
                    "select count(*) from workflowservice.workflow_version", Integer.class));
          });
    }
  }

  @Test
  void servesSignedTenantWorkflowRequests() throws Exception {
    var db = new JdbcTemplate(SOURCE);
    db.update(
        """
        insert into workflowservice.connector_allowlist
          (tenant_id, connector_code, step_kind, created_by, updated_by)
        values (?, 'sample', 'source', ?, ?)
        """,
        HTTP_TENANT,
        ACTOR,
        ACTOR);
    try (var client = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(WorkflowApplication.class, TestTokens.class)
                .properties(
                    "server.port=0",
                    "spring.datasource.url=" + DATABASE.getJdbcUrl(),
                    "spring.datasource.username=workflow_runtime",
                    "spring.datasource.password=synthetic",
                    "spring.main.lazy-initialization=true",
                    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1",
                    "arkaa.security.audience=sample")
                .run()) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String root = "http://127.0.0.1:" + port + "/api/workflow/v1/pipelines";
      String definition =
          """
          {"schemaVersion":1,"code":"sample","steps":[{"kind":"source","connector":"sample"}]}
          """;
      assertEquals(403, exchange(client, root, "POST", "viewer", definition).statusCode());
      var created = exchange(client, root, "POST", "editor", definition);
      assertEquals(201, created.statusCode(), created.body());
      String version = root + "/sample/versions/1";
      assertEquals(200, exchange(client, version, "GET", "editor", "").statusCode());
      assertEquals(404, exchange(client, version, "GET", "foreign", "").statusCode());
      String rows = "{\"rows\":[{\"item\":\"sample\"}]}";
      var dryRun = exchange(client, version + ":dry-run", "POST", "editor", rows);
      assertEquals(200, dryRun.statusCode(), dryRun.body());
      assertEquals("sample", JSON.readTree(dryRun.body()).get(0).path("item").asString());
      assertEquals(
          0,
          db.queryForObject(
              """
              select count(*) from workflowservice.workflow_definition
              where tenant_id = ? and published_version is not null
              """,
              Integer.class,
              HTTP_TENANT));
      assertEquals(
          0,
          db.queryForObject(
              "select count(*) from workflowservice.outbox_event where tenant_id = ?",
              Integer.class,
              HTTP_TENANT));
      assertEquals(
          403, exchange(client, version + ":publish", "POST", "editor", rows).statusCode());
      assertEquals(
          422,
          exchange(client, version + ":publish", "POST", "admin", "{\"rows\":[]}").statusCode());
      assertEquals(204, exchange(client, version + ":publish", "POST", "admin", rows).statusCode());
      assertEquals(
          1,
          db.queryForObject(
              """
              select published_version from workflowservice.workflow_definition where tenant_id = ?
              """,
              Integer.class,
              HTTP_TENANT));
    }
  }

  private static HttpResponse<String> exchange(
      HttpClient client, String url, String method, String token, String body) throws Exception {
    UUID tenant = token.equals("foreign") ? HTTP_FOREIGN : HTTP_TENANT;
    var request =
        HttpRequest.newBuilder(URI.create(url))
            .header("X-Tenant-Id", tenant.toString())
            .header("X-Facility-Id", ACTOR.toString())
            .header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", "sample-operation")
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  static class TestTokens {
    @Bean
    @Primary
    JwtDecoder testDecoder() {
      return value ->
          Jwt.withTokenValue(value)
              .header("alg", "RS256")
              .subject(ACTOR.toString())
              .claim("tenant_id", (value.equals("foreign") ? HTTP_FOREIGN : HTTP_TENANT).toString())
              .claim("facility_id", ACTOR.toString())
              .claim(
                  "realm_access",
                  Map.of("roles", value.equals("admin") ? List.of("tenant-admin") : List.of()))
              .claim(
                  "permissions",
                  value.equals("viewer") ? Map.of() : Map.of("HUB.EDITOR.EDIT", "TENANT"))
              .build();
    }
  }

  private static Jwt token(String role) {
    return Jwt.withTokenValue("synthetic")
        .header("alg", "RS256")
        .issuedAt(Instant.EPOCH)
        .expiresAt(Instant.EPOCH.plusSeconds(60))
        .claim("realm_access", Map.of("roles", List.of(role)))
        .build();
  }

  private static void setTenant(JdbcTemplate jdbc, UUID tenant) {
    jdbc.execute("set local role workflow_runtime");
    jdbc.queryForObject(
        "select set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
  }
}
