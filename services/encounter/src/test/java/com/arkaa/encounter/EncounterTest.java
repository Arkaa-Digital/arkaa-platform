package com.arkaa.encounter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.platform.persistence.ServiceMigrations;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class EncounterTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();
  private static final UUID PATIENT = UUID.randomUUID();
  private static final UUID INACTIVE_PATIENT = UUID.randomUUID();
  private static final UUID DEPARTMENT = UUID.randomUUID();
  private static final JsonMapper JSON = new JsonMapper();

  @Test
  void encountersAndEpisodes_followTheRulesAndStayInTheirTenantAndFacility() throws Exception {
    var admin = prepareDatabase();
    try (var client = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(EncounterApplication.class, TestTokens.class)
                .profiles("distributed")
                .properties(
                    "server.port=0",
                    "spring.datasource.url=" + DATABASE.getJdbcUrl(),
                    "spring.datasource.username=enc_runtime",
                    "spring.datasource.password=synthetic",
                    "spring.main.lazy-initialization=true",
                    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1",
                    "arkaa.security.audience=sample")
                .run()) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String encounters = "http://127.0.0.1:" + port + "/api/v1/encounters";
      String episodes = "http://127.0.0.1:" + port + "/api/v1/care-episodes";
      String op = input(PATIENT, "OP", null);

      assertEquals(403, send(client, "POST", encounters, "viewer", op, key()).statusCode());
      assertEquals(403, send(client, "POST", encounters, "own", op, key()).statusCode());
      assertEquals(403, send(client, "POST", encounters, "reader", op, key()).statusCode());
      var unknown =
          send(client, "POST", encounters, "editor", input(UUID.randomUUID(), "OP", null), key());
      assertEquals(422, unknown.statusCode());
      assertTrue(unknown.body().contains("ENC-PATIENT-UNKNOWN"));
      assertEquals(
          422,
          send(client, "POST", encounters, "editor", input(INACTIVE_PATIENT, "OP", null), key())
              .statusCode());
      assertEquals(
          400,
          send(client, "POST", encounters, "editor", "{\"patientId\":\"" + PATIENT + "\"}", key())
              .statusCode());

      String request = key();
      var started = send(client, "POST", encounters, "editor", op, request);
      assertEquals(201, started.statusCode(), started.body());
      assertEquals("\"0\"", started.headers().firstValue("ETag").orElseThrow());
      var encounter = JSON.readTree(started.body());
      assertEquals("IN_PROGRESS", encounter.path("status").asString());
      assertEquals(started.body(), send(client, "POST", encounters, "editor", op, request).body());
      assertEquals(
          409,
          send(client, "POST", encounters, "editor", input(PATIENT, "ER", null), request)
              .statusCode());

      String opUrl = encounters + "/" + encounter.path("id").asString();
      assertEquals(200, send(client, "GET", opUrl, "editor", "", key()).statusCode());
      assertEquals(404, send(client, "GET", opUrl, "other", "", key()).statusCode());
      assertEquals(404, send(client, "GET", opUrl, "elsewhere", "", key()).statusCode());

      var admitted = send(client, "POST", encounters, "editor", input(PATIENT, "IP", null), key());
      assertEquals(201, admitted.statusCode(), admitted.body());
      assertEquals(
          409,
          send(client, "POST", encounters, "editor", input(PATIENT, "IP", null), key())
              .statusCode());

      String finish = opUrl + "/finish";
      String completed = "{\"status\":\"COMPLETED\"}";
      assertEquals(404, send(client, "POST", finish, "other", completed, key()).statusCode());
      assertEquals(404, send(client, "POST", finish, "elsewhere", completed, key()).statusCode());
      assertEquals(403, send(client, "POST", finish, "reader", completed, key()).statusCode());
      assertEquals(200, send(client, "GET", opUrl, "reader", "", key()).statusCode());
      assertEquals(
          422,
          send(client, "POST", finish, "editor", "{\"status\":\"IN_PROGRESS\"}", key())
              .statusCode());
      assertEquals(
          422,
          send(client, "POST", finish, "editor", "{\"status\":\"COMPLETED\"}", key(), "0")
              .statusCode());
      assertEquals(
          409,
          send(client, "POST", finish, "editor", "{\"status\":\"COMPLETED\"}", key(), "\"7\"")
              .statusCode());
      var done = send(client, "POST", finish, "editor", "{\"status\":\"COMPLETED\"}", key());
      assertEquals(200, done.statusCode(), done.body());
      assertEquals("COMPLETED", JSON.readTree(done.body()).path("status").asString());
      assertEquals(
          409,
          send(client, "POST", finish, "editor", "{\"status\":\"CANCELLED\"}", key(), "\"1\"")
              .statusCode());

      var episode =
          send(
              client,
              "POST",
              episodes,
              "editor",
              "{\"patientId\":\"" + PATIENT + "\",\"episodeType\":\"DIALYSIS\"}",
              key());
      assertEquals(201, episode.statusCode(), episode.body());
      String episodeId = JSON.readTree(episode.body()).path("id").asString();
      var linked =
          send(client, "POST", encounters, "editor", input(PATIENT, "DAYCARE", episodeId), key());
      assertEquals(201, linked.statusCode(), linked.body());
      String episodeUrl = episodes + "/" + episodeId;
      assertEquals(200, send(client, "GET", episodeUrl, "editor", "", key()).statusCode());
      assertEquals(404, send(client, "GET", episodeUrl, "elsewhere", "", key()).statusCode());
      String close = episodeUrl + "/close";
      assertEquals(404, send(client, "POST", close, "other", "", key()).statusCode());
      assertEquals(200, send(client, "POST", close, "editor", "", key()).statusCode());
      assertEquals(409, send(client, "POST", close, "editor", "", key(), "\"1\"").statusCode());
      var afterClose =
          send(client, "POST", encounters, "editor", input(PATIENT, "DAYCARE", episodeId), key());
      assertEquals(422, afterClose.statusCode());
      assertTrue(afterClose.body().contains("ENC-EPISODE-INVALID"));

      assertEquals(4, events(admin, "enc.encounter.%"));
      // Audit: 2 encounter reads, 3 starts, 1 finish, 1 episode read, 1 open and 1 close.
      assertEquals(9, events(admin, "enc.audit.recorded.v1"));
      assertEquals(
          0,
          admin.queryForObject(
              """
              select count(*) from encounter_service.outbox_event
              where payload->>'type' = 'enc.audit.recorded.v1'
                and coalesce(payload->'data'->>'traceId', '') = ''
              """,
              Integer.class));
      assertEquals(
          List.of("CREATE", "UPDATE", "VIEW"),
          admin.queryForList(
              """
              select distinct payload->'data'->'data'->>'action'
              from encounter_service.outbox_event
              where payload->>'type' = 'enc.audit.recorded.v1' order by 1
              """,
              String.class));
      assertEquals(
          List.of("encounterId", "encounterType", "patientId", "status"),
          admin.queryForList(
              """
              select distinct jsonb_object_keys(payload->'data'->'data')
              from encounter_service.outbox_event where payload->>'type' like 'enc.encounter.%'
              order by 1
              """,
              String.class));
    }
  }

  private static int events(JdbcTemplate admin, String type) {
    return admin.queryForObject(
        "select count(*) from encounter_service.outbox_event where payload->>'type' like ?",
        Integer.class,
        type);
  }

  private static String input(UUID patient, String type, String episode) {
    return """
    {"patientId":"%s","encounterType":"%s","departmentId":"%s","payerClass":"CASH"%s}
    """
        .formatted(
            patient,
            type,
            DEPARTMENT,
            episode == null ? "" : ",\"careEpisodeId\":\"" + episode + "\"");
  }

  private static String key() {
    return UUID.randomUUID().toString();
  }

  private static HttpResponse<String> send(
      HttpClient client, String method, String url, String token, String body, String key)
      throws Exception {
    return send(client, method, url, token, body, key, "\"0\"");
  }

  private static HttpResponse<String> send(
      HttpClient client,
      String method,
      String url,
      String token,
      String body,
      String key,
      String match)
      throws Exception {
    boolean other = token.equals("other");
    boolean elsewhere = token.equals("elsewhere");
    return client.send(
        HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer " + token)
            .header("X-Tenant-Id", (other ? OTHER_TENANT : TENANT).toString())
            .header("X-Facility-Id", (elsewhere ? ACTOR : FACILITY).toString())
            .header("Content-Type", "application/json")
            .header("Idempotency-Key", key)
            .header("If-Match", match)
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static JdbcTemplate prepareDatabase() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "encounter_service");
    var admin = new JdbcTemplate(source);
    admin.execute("create role enc_runtime login password 'synthetic'");
    admin.execute("grant usage on schema encounter_service to enc_runtime");
    admin.execute(
        "grant select, insert, update on all tables in schema encounter_service to enc_runtime");
    admin.execute(
        "revoke insert, update, delete on encounter_service.patient_reference from enc_runtime");
    admin.execute("grant usage on all sequences in schema encounter_service to enc_runtime");
    for (var patient : new UUID[] {PATIENT, INACTIVE_PATIENT}) {
      admin.update(
          """
          insert into encounter_service.patient_reference
            (id, tenant_id, status, created_by, updated_by)
          values (?, ?, ?, ?, ?)
          """,
          patient,
          TENANT,
          patient.equals(PATIENT) ? "ACTIVE" : "INACTIVE",
          ACTOR,
          ACTOR);
    }
    return admin;
  }

  static class TestTokens {
    @Bean
    @Primary
    JwtDecoder testDecoder() {
      return token -> {
        var permissions =
            switch (token) {
              case "viewer" -> Map.<String, String>of();
              case "reader" -> Map.of("ENC.ENCOUNTER.VIEW", "FACILITY");
              case "own" -> Map.of("ENC.ENCOUNTER.VIEW", "OWN", "ENC.ENCOUNTER.MANAGE", "OWN");
              default ->
                  Map.of("ENC.ENCOUNTER.VIEW", "FACILITY", "ENC.ENCOUNTER.MANAGE", "FACILITY");
            };
        return Jwt.withTokenValue(token)
            .header("alg", "RS256")
            .subject(ACTOR.toString())
            .claim("tenant_id", (token.equals("other") ? OTHER_TENANT : TENANT).toString())
            .claim("facility_id", (token.equals("elsewhere") ? ACTOR : FACILITY).toString())
            .claim("permissions", permissions)
            .build();
      };
    }
  }
}
