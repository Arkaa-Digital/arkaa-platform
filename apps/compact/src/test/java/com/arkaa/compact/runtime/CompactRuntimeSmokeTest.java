package com.arkaa.compact.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.compact.CompactApplication;
import com.arkaa.platform.persistence.ServiceMigrations;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class CompactRuntimeSmokeTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void startsSelectedServicesForAProvisionedTenantAndSignedUser(@TempDir Path directory)
      throws Exception {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "configuration_service");
    ServiceMigrations.migrate(source, "organisation_service");
    ServiceMigrations.migrate(source, "auth_service");
    var sql = new JdbcTemplate(source);
    sql.execute("CREATE ROLE compact_config_fixture LOGIN PASSWORD 'fixture'");
    sql.execute("GRANT USAGE ON SCHEMA configuration_service TO compact_config_fixture");
    sql.execute(
        "GRANT SELECT ON ALL TABLES IN SCHEMA configuration_service TO compact_config_fixture");
    sql.execute("CREATE ROLE compact_org_fixture LOGIN PASSWORD 'fixture'");
    sql.execute("GRANT USAGE ON SCHEMA organisation_service TO compact_org_fixture");
    sql.execute("GRANT SELECT ON ALL TABLES IN SCHEMA organisation_service TO compact_org_fixture");

    sql.execute("CREATE ROLE compact_auth_fixture LOGIN PASSWORD 'fixture'");
    sql.execute("GRANT USAGE ON SCHEMA auth_service TO compact_auth_fixture");
    sql.execute("GRANT SELECT ON ALL TABLES IN SCHEMA auth_service TO compact_auth_fixture");

    var manifest = directory.resolve("customer.yaml");
    Files.writeString(
        manifest,
        """
        profile: compact
        runtimes:
          - name: compact
            modules: [TEN, CFG, IAM]
        """);
    String tenant = "00000000-0000-4000-8000-000000000001";
    String user = UUID.randomUUID().toString();
    String facility = "0190a000-0000-7000-8000-000000000001";
    sql.update(
        """
        INSERT INTO organisation_service.tenant_master
          (id, code, legal_name, display_name, slug, tenant_type, country_code, currency_code,
           default_timezone, plan_tier, deployment_profile, data_region, contract_start,
           primary_contact, status, created_by, updated_by)
        VALUES (?, 'FIXTURE', 'Fixture Organisation', 'Fixture Tenant', 'fixture', 'GROUP',
                'IN', 'INR', 'Asia/Kolkata', 'GROWTH', 'COMPACT', 'in-west', DATE '2026-01-01',
                '{}', 'ACTIVE', ?, ?)
        """,
        UUID.fromString(tenant),
        UUID.fromString(user),
        UUID.fromString(user));
    sql.update(
        """
        INSERT INTO auth_service.user_master
          (id, tenant_id, identity_subject, enabled, created_by, updated_by)
        VALUES (?, ?, ?, true, ?, ?)
        """,
        UUID.fromString("0190a000-0000-7000-8000-000000000002"),
        UUID.fromString(tenant),
        UUID.fromString(user),
        UUID.fromString(user),
        UUID.fromString(user));
    var signingKey = new RSAKeyGenerator(2048).keyID("fixture").generate();
    var issuerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    String issuer = "http://127.0.0.1:" + issuerServer.getAddress().getPort();
    issuerServer.createContext(
        "/.well-known/openid-configuration",
        exchange ->
            json(
                exchange,
                """
                {"issuer":"%s","jwks_uri":"%s/keys","id_token_signing_alg_values_supported":["RS256"]}
                """
                    .formatted(issuer, issuer)));
    issuerServer.createContext(
        "/keys", exchange -> json(exchange, new JWKSet(signingKey.toPublicJWK()).toString()));
    issuerServer.start();
    try (var client = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(CompactApplication.class)
                .run(
                    "--server.port=0",
                    "--arkaa.session.preview-user=" + user,
                    "--arkaa.compact.manifest=" + manifest,
                    "--arkaa.compact.services.configuration.url=" + DATABASE.getJdbcUrl(),
                    "--arkaa.compact.services.configuration.username=compact_config_fixture",
                    "--arkaa.compact.services.configuration.password=fixture",
                    "--arkaa.compact.services.organisation.url=" + DATABASE.getJdbcUrl(),
                    "--arkaa.compact.services.organisation.username=compact_org_fixture",
                    "--arkaa.compact.services.organisation.password=fixture",
                    "--arkaa.compact.services.auth.url=" + DATABASE.getJdbcUrl(),
                    "--arkaa.compact.services.auth.username=compact_auth_fixture",
                    "--arkaa.compact.services.auth.password=fixture",
                    "--arkaa.auth.facility-key="
                        + java.util.Base64.getEncoder()
                            .encodeToString(signingKey.getModulus().decode()),
                    "--spring.security.oauth2.resourceserver.jwt.issuer-uri=" + issuer)) {
      var now = Clock.systemUTC().instant();
      var jwt =
          new SignedJWT(
              new JWSHeader.Builder(JWSAlgorithm.RS256)
                  .type(JOSEObjectType.JWT)
                  .keyID(signingKey.getKeyID())
                  .build(),
              new JWTClaimsSet.Builder()
                  .issuer(issuer)
                  .subject(user)
                  .audience("arkaa-platform")
                  .issueTime(Date.from(now))
                  .expirationTime(Date.from(now.plusSeconds(120)))
                  .claim("typ", "Bearer")
                  .claim("tenant_id", tenant)
                  .claim("facility_id", facility)
                  .claim(
                      "permissions",
                      Map.of("MDM.MASTER.VIEW", "TENANT", "TEN.PROFILE.EDIT", "TENANT"))
                  .build());
      jwt.sign(new RSASSASigner(signingKey));
      String root =
          "http://127.0.0.1:" + ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String session = jwt.serialize();
      var denied = get(client, root + "/api/v1/me", session, tenant, facility);
      assertEquals(403, denied.statusCode(), denied.body());
      assertTrue(denied.body().contains("SESSION-ACCESS-DENIED"));
      var permissions =
          get(client, root + "/api/auth/v1/me/permissions", session, tenant, facility);
      assertEquals(403, permissions.statusCode(), permissions.body());
      assertTrue(permissions.body().contains("SESSION-ACCESS-DENIED"));
      var profile = get(client, root + "/api/organisation/v1/profile", session, tenant, facility);
      assertEquals(200, profile.statusCode(), profile.body());
      assertTrue(profile.body().contains("Fixture Tenant"));
      var settings =
          get(
              client,
              root + "/api/configuration/v1/global-indicators?module=PAT",
              session,
              tenant,
              facility);
      assertEquals(200, settings.statusCode(), settings.body());
      assertTrue(settings.body().contains("items"));
      assertEquals(
          404,
          get(client, root + "/api/workflow/v1/pipelines", session, tenant, facility).statusCode());
      assertEquals(
          404, get(client, root + "/api/v1/patients", session, tenant, facility).statusCode());
      assertEquals(
          404,
          get(client, root + "/api/v1/patients/" + UUID.randomUUID(), session, tenant, facility)
              .statusCode());
    } finally {
      issuerServer.stop(0);
    }
  }

  private static HttpResponse<String> get(
      HttpClient client, String uri, String token, String tenant, String facility)
      throws Exception {
    return client.send(
        HttpRequest.newBuilder(URI.create(uri))
            .header("Authorization", "Bearer " + token)
            .header("X-Tenant-Id", tenant)
            .header("X-Facility-Id", facility)
            .GET()
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static void json(HttpExchange exchange, String value) throws IOException {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(200, bytes.length);
    try (var output = exchange.getResponseBody()) {
      output.write(bytes);
    }
  }
}
