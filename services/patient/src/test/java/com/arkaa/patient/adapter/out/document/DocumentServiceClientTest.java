package com.arkaa.patient.adapter.out.document;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.arkaa.patient.adapter.out.document.DocumentServiceClient.Request;
import com.arkaa.patient.adapter.out.document.DocumentServiceClient.TemplateMissing;
import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

class DocumentServiceClientTest {
  private static final String BASE = "https://documents.test";
  private final UUID tenant = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

  private DocumentServiceClient client(Optional<String> credential) {
    return new DocumentServiceClient(builder.build(), "files.test", (t, f) -> credential);
  }

  private static Request card() {
    return new Request(
        "PATIENT_CARD",
        "en",
        "PATIENT",
        UUID.randomUUID(),
        UUID.randomUUID(),
        "UH-0001",
        "Demo Hospital",
        Map.of("aadhaar", "XXXX XXXX 1234"));
  }

  @Test
  void sendsTheServiceCredentialScopeAndIdempotencyKey() {
    var document = UUID.randomUUID();
    server
        .expect(requestTo(BASE + DocumentServiceClient.PATH))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header("Authorization", "Bearer service-token"))
        .andExpect(header("Idempotency-Key", key.toString()))
        .andExpect(header("X-Tenant-Id", tenant.toString()))
        .andExpect(header("X-Facility-Id", facility.toString()))
        .andExpect(content().string(containsString("\"templateCode\":\"PATIENT_CARD\"")))
        .andExpect(content().string(containsString("\"aadhaar\":\"XXXX XXXX 1234\"")))
        .andRespond(
            withSuccess(
                "{\"documentId\":\"" + document + "\",\"downloadUrl\":\"https://files.test/d\"}",
                MediaType.APPLICATION_JSON));
    var rendered = client(Optional.of("service-token")).generate(tenant, facility, key, card());
    assertEquals(document, rendered.documentId());
    assertEquals("https://files.test/d", rendered.downloadUrl());
    server.verify();
  }

  @Test
  void noCredentialMeansNoCall() {
    assertThrows(
        DocumentServiceUnavailable.class,
        () -> client(Optional.empty()).generate(tenant, facility, key, card()));
    assertThrows(
        DocumentServiceUnavailable.class,
        () -> client(Optional.of(" ")).generate(tenant, facility, key, card()));
    server.verify();
  }

  @Test
  void failuresAnswerUnavailableAndAMissingTemplateIsNamed() {
    server.expect(requestTo(BASE + DocumentServiceClient.PATH)).andRespond(withServerError());
    server
        .expect(requestTo(BASE + DocumentServiceClient.PATH))
        .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT));
    server
        .expect(requestTo(BASE + DocumentServiceClient.PATH))
        .andRespond(
            withSuccess(
                "{\"documentId\":\""
                    + UUID.randomUUID()
                    + "\",\"downloadUrl\":\"http://x.test/d\"}",
                MediaType.APPLICATION_JSON));
    var c = client(Optional.of("service-token"));
    assertThrows(DocumentServiceUnavailable.class, () -> c.generate(tenant, facility, key, card()));
    assertThrows(TemplateMissing.class, () -> c.generate(tenant, facility, key, card()));
    assertThrows(DocumentServiceUnavailable.class, () -> c.generate(tenant, facility, key, card()));
    server.verify();
  }

  @Test
  void refusesAnAddressThatIsNotPlainHttps() {
    var refused =
        new String[] {"http://documents.test", "https://user@documents.test", "https://d.test/?a"};
    for (var address : refused) {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              new DocumentServiceClient(
                  URI.create(address), "files.test", (t, f) -> Optional.of("x")));
    }
  }

  @Test
  void acceptsADownloadLinkOnlyOnTheConfiguredHost() {
    var c = client(Optional.of("service-token"));
    assertTrue(c.trustedLink(URI.create("https://files.test/d?sig=1")));
    assertTrue(c.trustedLink(URI.create("https://FILES.test/d")));
    assertTrue(c.trustedLink(URI.create("https://files.test:443/d")));
    assertFalse(c.trustedLink(URI.create("https://files.test:8443/d")));
    assertFalse(c.trustedLink(URI.create("https://other.test/d")));
    assertFalse(c.trustedLink(URI.create("https://files.test.other.test/d")));
    assertFalse(c.trustedLink(URI.create("https://user@files.test/d")));
    assertFalse(c.trustedLink(URI.create("http://files.test/d")));
    assertFalse(c.trustedLink(null));
    var unconfigured = new DocumentServiceClient(builder.build(), " ", (t, f) -> Optional.of("x"));
    assertFalse(unconfigured.trustedLink(URI.create("https://files.test/d")));
  }

  @Test
  void aLinkOnAnotherHostRecordsNothing() {
    server
        .expect(requestTo(BASE + DocumentServiceClient.PATH))
        .andRespond(
            withSuccess(
                "{\"documentId\":\""
                    + UUID.randomUUID()
                    + "\",\"downloadUrl\":\"https://elsewhere.test/d\"}",
                MediaType.APPLICATION_JSON));
    assertThrows(
        DocumentServiceUnavailable.class,
        () -> client(Optional.of("service-token")).generate(tenant, facility, key, card()));
    server.verify();
  }

  @Test
  void trustsAnInternalCertificateOnlyWhenGivenItsContext(@TempDir Path directory)
      throws Exception {
    var store = KeyStore.getInstance("PKCS12");
    try (InputStream in = Files.newInputStream(internalKeyStore(directory))) {
      store.load(in, "fixture".toCharArray());
    }
    var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keys.init(store, "fixture".toCharArray());
    var serverTls = SSLContext.getInstance("TLS");
    serverTls.init(keys.getKeyManagers(), null, null);
    var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    trust.init(store);
    var clientTls = SSLContext.getInstance("TLS");
    clientTls.init(null, trust.getTrustManagers(), null);

    var https = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    https.setHttpsConfigurator(new HttpsConfigurator(serverTls));
    https.createContext(
        "/",
        exchange -> {
          exchange.sendResponseHeaders(204, -1);
          exchange.close();
        });
    https.start();
    try {
      var address = URI.create("https://127.0.0.1:" + https.getAddress().getPort());
      var trusted = DocumentServiceClient.secureClient(address, clientTls);
      assertEquals(
          HttpStatus.NO_CONTENT,
          trusted.get().uri("/").retrieve().toBodilessEntity().getStatusCode());
      var untrusted = DocumentServiceClient.secureClient(address, null);
      assertThrows(
          RestClientException.class, () -> untrusted.get().uri("/").retrieve().toBodilessEntity());
    } finally {
      https.stop(0);
    }
  }

  /** A throw-away key store for 127.0.0.1, as the compact runtime's internal TLS uses. */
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
}
