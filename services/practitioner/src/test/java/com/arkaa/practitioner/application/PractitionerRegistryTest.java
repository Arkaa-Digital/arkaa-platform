package com.arkaa.practitioner.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.platform.persistence.ServiceMigrations;
import com.arkaa.practitioner.PractitionerApplication;
import com.arkaa.practitioner.adapter.out.persistence.PractitionerStore;
import com.arkaa.practitioner.domain.PractitionerInput;
import com.arkaa.practitioner.domain.PractitionerInput.Engagement;
import com.arkaa.practitioner.domain.PractitionerInput.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class PractitionerRegistryTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  @Test
  void register_doctorWithoutEmploymentLink_isPendingAndIdempotent() throws Exception {
    try (var connection = source().getConnection()) {
      connection.setAutoCommit(false);
      var client = JdbcClient.create(new SingleConnectionDataSource(connection, true));
      client.sql("set local role practitioner_fixture").update();
      bindTenant(client, TENANT);
      var registry = new PractitionerRegistry(new PractitionerStore(client));
      UUID request = UUID.randomUUID();
      var profile = registry.register(TENANT, ACTOR, request, fixture("PRC-001"));
      assertEquals("PENDING_CREDENTIALING", profile.status());
      assertEquals(0L, profile.version());
      assertEquals(profile, registry.register(TENANT, ACTOR, request, fixture("PRC-001")));
      assertThrows(
          PractitionerRegistry.RequestConflict.class,
          () -> registry.register(TENANT, ACTOR, request, fixture("PRC-002")));
      UUID department = UUID.randomUUID();
      UUID approval = UUID.randomUUID();
      var assignment =
          new PractitionerRepository.Assignment(
              ACTOR,
              department,
              approval,
              LocalDate.now(),
              LocalDate.now().plusDays(1),
              true,
              true,
              false);
      assertFalse(registry.assign(TENANT, ACTOR, profile.id(), assignment));
      var admin = JdbcClient.create(source());
      seedDepartment(admin, department);
      assertFalse(registry.assign(TENANT, ACTOR, profile.id(), assignment));
      seedApproval(admin, department, approval, profile.id());
      assertFalse(
          registry.assign(
              TENANT,
              ACTOR,
              profile.id(),
              new PractitionerRepository.Assignment(
                  ACTOR,
                  department,
                  approval,
                  LocalDate.now(),
                  LocalDate.now().plusDays(1),
                  true,
                  true,
                  true)));
      assertEquals(true, registry.assign(TENANT, ACTOR, profile.id(), assignment));
      assertEquals(java.util.List.of(assignment), registry.assignments(TENANT, profile.id()));
      bindTenant(client, OTHER_TENANT);
      assertEquals(java.util.List.of(), registry.assignments(OTHER_TENANT, profile.id()));
      assertFalse(registry.find(OTHER_TENANT, profile.id()).isPresent());
      connection.rollback();
    }
  }

  @Test
  void register_caseVariantRegistration_isRejectedWithinTheSameTenant() throws Exception {
    try (var connection = source().getConnection()) {
      connection.setAutoCommit(false);
      var client = JdbcClient.create(new SingleConnectionDataSource(connection, true));
      client.sql("set local role practitioner_fixture").update();
      bindTenant(client, TENANT);
      var registry = new PractitionerRegistry(new PractitionerStore(client));
      registry.register(TENANT, ACTOR, UUID.randomUUID(), fixture("PRC-001"));
      assertThrows(
          DuplicateKeyException.class,
          () -> registry.register(TENANT, ACTOR, UUID.randomUUID(), fixture("prc-001")));
      connection.rollback();
    }
  }

  @Test
  void profileApi_enforcesRegistryPermissionAndTenantBoundary() throws Exception {
    source();
    try (var client = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(PractitionerApplication.class, TestTokens.class)
                .properties(
                    "server.port=0",
                    "spring.datasource.url=" + DATABASE.getJdbcUrl(),
                    "spring.datasource.username=practitioner_fixture",
                    "spring.datasource.password=fixture",
                    "spring.main.lazy-initialization=true",
                    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1",
                    "arkaa.security.audience=sample")
                .run()) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String endpoint = "http://127.0.0.1:" + port + "/api/v1/practitioners";
      String input =
          """
          {"practitionerType":"DOCTOR","fullName":"Example Doctor","mobile":"+12025550123",
           "engagementType":"VISITING","council":"Example Council","registrationNumber":"PRC-HTTP"}
          """;
      var create =
          request(endpoint, "editor", TENANT)
              .header("Content-Type", "application/json")
              .header("Idempotency-Key", UUID.randomUUID().toString())
              .POST(HttpRequest.BodyPublishers.ofString(input))
              .build();
      var created = client.send(create, HttpResponse.BodyHandlers.ofString());
      assertEquals(201, created.statusCode());
      String profile =
          endpoint
              + "/"
              + created
                  .headers()
                  .firstValue("Location")
                  .orElseThrow()
                  .substring("/api/v1/practitioners/".length());
      String facilities = profile + "/facilities";
      assertEquals(
          "[]",
          client
              .send(
                  request(facilities, "editor", TENANT).build(),
                  HttpResponse.BodyHandlers.ofString())
              .body());
      UUID department = UUID.randomUUID();
      UUID approval = UUID.randomUUID();
      String payload =
          """
          {"facilityId":"%s","departmentId":"%s","approvalId":"%s","validFrom":"%s",
           "validTo":"%s","primary":false,"canAdmit":true,"canOperate":false}
          """
              .formatted(ACTOR, department, approval, LocalDate.now(), LocalDate.now().plusDays(1));
      var viewer = assignmentRequest(facilities, "viewer", payload);
      assertEquals(403, client.send(viewer, HttpResponse.BodyHandlers.discarding()).statusCode());
      var assign = assignmentRequest(facilities, "editor", payload);
      var rejected = client.send(assign, HttpResponse.BodyHandlers.ofString());
      assertEquals(422, rejected.statusCode());
      assertTrue(
          rejected
              .headers()
              .firstValue("Content-Type")
              .orElseThrow()
              .startsWith("application/problem+json"));
      assertTrue(rejected.body().contains("PRC-ASSIGNMENT-UNVERIFIED"));
      assertFalse(rejected.body().contains(approval.toString()));
      var admin = JdbcClient.create(source());
      seedDepartment(admin, department);
      seedApproval(
          admin,
          department,
          approval,
          UUID.fromString(profile.substring(profile.lastIndexOf('/') + 1)));
      assertEquals(204, client.send(assign, HttpResponse.BodyHandlers.discarding()).statusCode());
      var saved =
          client.send(
              request(facilities, "editor", TENANT).build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(200, saved.statusCode());
      assertTrue(saved.body().contains(approval.toString()));
      assertEquals(
          "[]",
          client
              .send(
                  request(facilities, "other", OTHER_TENANT).build(),
                  HttpResponse.BodyHandlers.ofString())
              .body());
      assertEquals(409, client.send(assign, HttpResponse.BodyHandlers.discarding()).statusCode());
      admin
          .sql("update practitioner_service.credential_approval set approved=false where id=?")
          .param(approval)
          .update();
      assertEquals(422, client.send(assign, HttpResponse.BodyHandlers.discarding()).statusCode());
      assertEquals(
          403,
          client
              .send(
                  request(profile, "viewer", TENANT).build(),
                  HttpResponse.BodyHandlers.discarding())
              .statusCode());
      assertEquals(
          404,
          client
              .send(
                  request(profile, "other", OTHER_TENANT).build(),
                  HttpResponse.BodyHandlers.discarding())
              .statusCode());
      assertEquals(
          200,
          client
              .send(
                  request(profile, "editor", TENANT).build(),
                  HttpResponse.BodyHandlers.discarding())
              .statusCode());
    }
  }

  private static void seedDepartment(JdbcClient admin, UUID department) {
    admin
        .sql(
            "insert into practitioner_service.department_location"
                + " (id,tenant_id,facility_id,created_by,updated_by) values (?,?,?,?,?)")
        .params(department, TENANT, ACTOR, ACTOR, ACTOR)
        .update();
  }

  private static void seedApproval(
      JdbcClient admin, UUID department, UUID approval, UUID practitioner) {
    admin
        .sql(
            "insert into practitioner_service.credential_approval"
                + " (id,tenant_id,facility_id,department_id,practitioner_id,can_admit,approved,valid_from,valid_to,created_by,updated_by)"
                + " values (?,?,?,?,?,true,true,current_date,current_date+2,?,?)")
        .params(approval, TENANT, ACTOR, department, practitioner, ACTOR, ACTOR)
        .update();
  }

  private static HttpRequest assignmentRequest(String uri, String token, String payload) {
    return request(uri, token, TENANT)
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(payload))
        .build();
  }

  private static HttpRequest.Builder request(String uri, String token, UUID tenant) {
    return HttpRequest.newBuilder(URI.create(uri))
        .header("Authorization", "Bearer " + token)
        .header("X-Tenant-Id", tenant.toString())
        .header("X-Facility-Id", ACTOR.toString());
  }

  static class TestTokens {
    @Bean
    @Primary
    JwtDecoder testDecoder() {
      return token ->
          Jwt.withTokenValue(token)
              .header("alg", "RS256")
              .subject(ACTOR.toString())
              .claim("tenant_id", (token.equals("other") ? OTHER_TENANT : TENANT).toString())
              .claim("facility_id", ACTOR.toString())
              .claim(
                  "permissions",
                  token.equals("viewer")
                      ? Map.of()
                      : Map.of(
                          "PRC.S01.VIEW",
                          "TENANT",
                          "PRC.S02.CREATE",
                          "TENANT",
                          "PRC.S02.EDIT",
                          "TENANT"))
              .build();
    }
  }

  private static PGSimpleDataSource source() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "practitioner_service");
    var admin = JdbcClient.create(source);
    admin
        .sql(
            """
            DO $$ BEGIN
              CREATE ROLE practitioner_fixture LOGIN PASSWORD 'fixture';
            EXCEPTION WHEN duplicate_object THEN NULL;
            END $$;
            """)
        .update();
    admin.sql("grant usage on schema practitioner_service to practitioner_fixture").update();
    admin
        .sql(
            "grant select on all tables in schema practitioner_service to"
                + " practitioner_fixture")
        .update();
    admin
        .sql(
            "grant insert on practitioner_service.practitioner_master, practitioner_service.practitioner_facility_map to practitioner_fixture")
        .update();
    return source;
  }

  private static void bindTenant(JdbcClient client, UUID tenant) {
    client
        .sql("select pg_catalog.set_config('app.tenant_id', ?, true)")
        .param(tenant.toString())
        .query(String.class)
        .single();
  }

  private static PractitionerInput fixture(String number) {
    return new PractitionerInput(
        Type.DOCTOR,
        "Example Practitioner",
        "+12025550123",
        Engagement.VISITING,
        "Example Council",
        number,
        LocalDate.of(2028, 4, 1));
  }
}
