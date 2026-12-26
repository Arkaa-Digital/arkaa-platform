package com.arkaa.compact.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.compact.CompactApplication;
import com.arkaa.platform.persistence.ServiceMigrations;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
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
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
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
    ServiceMigrations.migrate(source, "audit_service");
    var sql = new JdbcTemplate(source);
    sql.execute("CREATE ROLE compact_audit_fixture LOGIN PASSWORD 'fixture'");
    sql.execute("GRANT USAGE ON SCHEMA audit_service TO compact_audit_fixture");
    sql.execute("GRANT SELECT ON audit_service.audit_log TO compact_audit_fixture");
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
            modules: [TEN, CFG, IAM, AUD]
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
                    "--arkaa.compact.services.audit.url=" + DATABASE.getJdbcUrl(),
                    "--arkaa.compact.services.audit.username=compact_audit_fixture",
                    "--arkaa.compact.services.audit.password=fixture",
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
                      Map.of(
                          "MDM.MASTER.VIEW",
                          "TENANT",
                          "TEN.PROFILE.EDIT",
                          "TENANT",
                          "AUD.LOG.VIEW",
                          "TENANT"))
                  .build());
      jwt.sign(new RSASSASigner(signingKey));
      String root =
          "http://127.0.0.1:" + ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String session = jwt.serialize();
      var audit =
          get(
              client,
              root + "/api/v1/audit/events?from=2026-12-01&to=2026-12-31",
              session,
              tenant,
              facility);
      assertEquals(200, audit.statusCode(), audit.body());
      assertTrue(audit.body().contains("items"));
      var denied = get(client, root + "/api/v1/me", session, tenant, facility);
      assertEquals(403, denied.statusCode(), denied.body());
      assertTrue(denied.body().contains("SESSION-ACCESS-DENIED"));
      var permissions =
          get(client, root + "/api/auth/v1/me/permissions", session, tenant, facility);
      assertEquals(403, permissions.statusCode(), permissions.body());
      assertTrue(permissions.body().contains("SESSION-ACCESS-DENIED"));
      // CORE-050: identity administration reaches the auth service, which refuses this caller
      // (no identity permission) with its own problem, not the runtime's catch-all refusal.
      var identity = get(client, root + "/api/v1/identity/settings", session, tenant, facility);
      assertEquals(403, identity.statusCode(), identity.body());
      assertTrue(identity.body().contains("IDENTITY-ACCESS-DENIED"), identity.body());
      var users = get(client, root + "/api/v1/identity/users", session, tenant, facility);
      assertEquals(403, users.statusCode(), users.body());
      assertTrue(users.body().contains("IDENTITY-ACCESS-DENIED"), users.body());
      assertFalse(users.body().contains("\"items\""), users.body());
      var anonymous =
          client.send(
              HttpRequest.newBuilder(URI.create(root + "/api/v1/identity/settings")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      assertEquals(401, anonymous.statusCode(), anonymous.body());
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

  @Test
  void registersAndReadsBackAPatientWithAFrontOfficeToken(@TempDir Path directory)
      throws Exception {
    String tenant = "00000000-0000-4000-8000-000000000011";
    String facility = "0190a000-0000-7000-8000-000000000011";
    String user = UUID.randomUUID().toString();
    String patients = patientDatabase(tenant, facility, user);
    var manifest = directory.resolve("customer.yaml");
    Files.writeString(
        manifest,
        """
        profile: compact
        runtimes:
          - name: compact
            modules: [PAT]
        """);
    var signingKey = new RSAKeyGenerator(2048).keyID("fixture").generate();
    var issuerServer = issuer(signingKey);
    String issuer = "http://127.0.0.1:" + issuerServer.getAddress().getPort();
    var keys = Base64.getEncoder();
    var internalTls = internalKeyStore(directory);
    try (var client = HttpClient.newHttpClient();
        var app =
            new SpringApplicationBuilder(CompactApplication.class)
                .run(
                    "--server.port=0",
                    "--arkaa.session.preview-user=" + user,
                    "--arkaa.compact.manifest=" + manifest,
                    // The patient service is reached over the internal TLS route (CORE-046).
                    "--arkaa.compact.internal-tls.key-store=" + internalTls,
                    "--arkaa.compact.internal-tls.key-store-password=fixture",
                    "--arkaa.compact.services.patient.url=" + patients,
                    "--arkaa.compact.services.patient.username=compact_patient_fixture",
                    "--arkaa.compact.services.patient.password=fixture",
                    "--arkaa.patient.key-version=fixture",
                    "--arkaa.patient.encryption-key=" + keys.encodeToString(new byte[32]),
                    "--arkaa.patient.search-key=" + keys.encodeToString(filled(32, (byte) 1)),
                    "--spring.security.oauth2.resourceserver.jwt.issuer-uri=" + issuer)) {
      String root =
          "http://127.0.0.1:" + ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String frontOffice =
          token(
              signingKey,
              issuer,
              user,
              tenant,
              facility,
              Map.of("PAT.PATIENT.CREATE", "FACILITY", "PAT.PATIENT.READ", "FACILITY"));
      var reader = Map.of("PAT.PATIENT.READ", "FACILITY");
      String readOnly = token(signingKey, issuer, user, tenant, facility, reader);
      String registration =
          """
          {"firstName":"Asha","lastName":"Rao","gender":"FEMALE","mobile":"9876543210",
           "dateOfBirth":"1990-05-01"}
          """;

      var refused =
          post(client, root + "/api/v1/patients", readOnly, tenant, facility, registration);
      assertEquals(403, refused.statusCode(), refused.body());

      var created =
          post(client, root + "/api/v1/patients", frontOffice, tenant, facility, registration);
      assertEquals(201, created.statusCode(), created.body());
      assertTrue(created.body().contains("\"uhid\":\"OPD00000001\""), created.body());
      assertFalse(created.body().contains("9876543210"), "mobile number is masked");
      var id = Pattern.compile("\"id\":\"([0-9a-f-]{36})\"").matcher(created.body());
      assertTrue(id.find(), created.body());

      var details =
          get(client, root + "/api/v1/patients/" + id.group(1), frontOffice, tenant, facility);
      assertEquals(200, details.statusCode(), details.body());
      assertTrue(details.body().contains("OPD00000001"), details.body());

      // CORE-049: the router hands X-Export-Id to the service. No audit service runs here, so a
      // page that carries one is refused (fail closed) while the same page without one is served.
      String search = "{\"searchType\":\"ALL\",\"limit\":1}";
      var listed =
          post(client, root + "/api/v1/patients/search", readOnly, tenant, facility, search);
      assertEquals(200, listed.statusCode(), listed.body());
      var exported =
          client.send(
              HttpRequest.newBuilder(URI.create(root + "/api/v1/patients/search"))
                  .header("Authorization", "Bearer " + readOnly)
                  .header("X-Tenant-Id", tenant)
                  .header("X-Facility-Id", facility)
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .header("X-Export-Id", UUID.randomUUID().toString())
                  .header("Content-Type", "application/json")
                  .POST(HttpRequest.BodyPublishers.ofString(search))
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertEquals(403, exported.statusCode(), exported.body());
      assertFalse(exported.body().contains("OPD00000001"), "no rows without a confirmed export");
    } finally {
      issuerServer.stop(0);
    }
  }

  /** A separate database provisioned like production: owner migrates, a login in the app role. */
  private static String patientDatabase(String tenant, String facility, String user)
      throws Exception {
    var admin = new PGSimpleDataSource();
    admin.setURL(DATABASE.getJdbcUrl());
    admin.setUser(DATABASE.getUsername());
    admin.setPassword(DATABASE.getPassword());
    new JdbcTemplate(admin).execute("CREATE DATABASE patient_fixture");
    String url =
        DATABASE.getJdbcUrl().replace("/" + DATABASE.getDatabaseName(), "/patient_fixture");
    var source = new PGSimpleDataSource();
    source.setURL(url);
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    var sql = new JdbcTemplate(source);
    String provisioning =
        Files.readString(Path.of("..", "..", "config", "provision-service-schemas.sql"));
    sql.execute(provisioning);
    var owner = new PGSimpleDataSource();
    owner.setURL(url);
    owner.setUser(DATABASE.getUsername());
    owner.setPassword(DATABASE.getPassword());
    owner.setOptions("-c role=patient_service_owner");
    ServiceMigrations.migrate(owner, "patient_service");
    sql.execute(provisioning);
    sql.execute(
        "CREATE ROLE compact_patient_fixture LOGIN PASSWORD 'fixture' IN ROLE patient_service_app");
    sql.update(
        """
        INSERT INTO patient_service.patient_uhid_series
          (id, tenant_id, facility_id, prefix, created_by, updated_by)
        VALUES (gen_random_uuid(), ?, ?, 'OPD', ?, ?)
        """,
        UUID.fromString(tenant),
        UUID.fromString(facility),
        UUID.fromString(user),
        UUID.fromString(user));
    return url;
  }

  @Test
  void refusesTheDocumentServiceWithoutInternalTls(@TempDir Path directory) throws Exception {
    var manifest = directory.resolve("customer.yaml");
    Files.writeString(
        manifest,
        """
        profile: compact
        runtimes:
          - name: compact
            modules: [DOC]
        """);
    Map<String, Object> settings = Map.of("arkaa.compact.manifest", manifest.toString());
    var environment = new StandardEnvironment();
    environment.getPropertySources().addFirst(new MapPropertySource("fixture", settings));
    var refused = assertThrows(IllegalStateException.class, () -> new CompactRuntime(environment));
    assertTrue(refused.getMessage().contains("internal-tls"), refused.getMessage());
  }

  /** A throw-away key store for 127.0.0.1, as a deployment's throw-away CA would issue. */
  private static Path internalKeyStore(Path directory) throws Exception {
    var store = directory.resolve("internal-tls.p12");
    var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    var process =
        new ProcessBuilder(
                keytool,
                "-genkeypair",
                "-alias",
                "compact-internal",
                "-keyalg",
                "EC",
                "-groupname",
                "secp256r1",
                "-dname",
                "CN=127.0.0.1",
                "-ext",
                "SAN=ip:127.0.0.1",
                "-validity",
                "1",
                "-storetype",
                "PKCS12",
                "-keystore",
                store.toString(),
                "-storepass",
                "fixture")
            .redirectErrorStream(true)
            .start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertEquals(0, process.waitFor(), output);
    return store;
  }

  private static byte[] filled(int length, byte value) {
    var bytes = new byte[length];
    Arrays.fill(bytes, value);
    return bytes;
  }

  private static HttpServer issuer(RSAKey signingKey) throws IOException {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    String issuer = "http://127.0.0.1:" + server.getAddress().getPort();
    server.createContext(
        "/.well-known/openid-configuration",
        exchange ->
            json(
                exchange,
                """
                {"issuer":"%s","jwks_uri":"%s/keys","id_token_signing_alg_values_supported":["RS256"]}
                """
                    .formatted(issuer, issuer)));
    server.createContext(
        "/keys", exchange -> json(exchange, new JWKSet(signingKey.toPublicJWK()).toString()));
    server.start();
    return server;
  }

  private static String token(
      RSAKey signingKey,
      String issuer,
      String user,
      String tenant,
      String facility,
      Map<String, String> permissions)
      throws Exception {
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
                .claim("permissions", permissions)
                .build());
    jwt.sign(new RSASSASigner(signingKey));
    return jwt.serialize();
  }

  private static HttpResponse<String> post(
      HttpClient client, String uri, String token, String tenant, String facility, String body)
      throws Exception {
    return client.send(
        HttpRequest.newBuilder(URI.create(uri))
            .header("Authorization", "Bearer " + token)
            .header("X-Tenant-Id", tenant)
            .header("X-Facility-Id", facility)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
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
