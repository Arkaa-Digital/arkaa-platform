package com.arkaa.patient.adapter.out.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ServiceDocumentCredentialsTest {
  private static final String CLIENT = "arkaa-patient-service";
  private final UUID tenant = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private final AtomicInteger secretReads = new AtomicInteger();

  private static DocumentServiceClient.Request card() {
    return new DocumentServiceClient.Request(
        "PATIENT_CARD",
        "en",
        "PATIENT",
        UUID.randomUUID(),
        UUID.randomUUID(),
        "UH-0001",
        "Demo Hospital",
        Map.of("aadhaar", "XXXX XXXX 1234"));
  }

  /** The document service must never be called when no credential is available. */
  private void assertNothingSent(DocumentServiceClient.Credentials credentials) {
    var builder = RestClient.builder().baseUrl("https://documents.test");
    var server = MockRestServiceServer.bindTo(builder).build();
    var client = new DocumentServiceClient(builder.build(), "files.test", credentials);
    assertThrows(
        DocumentServiceUnavailable.class,
        () -> client.generate(tenant, facility, UUID.randomUUID(), card()));
    server.verify();
  }

  private String countedSecret() {
    secretReads.incrementAndGet();
    return "secret";
  }

  @Test
  void withoutAConfiguredClientThereIsNoCredential() {
    String[][] settings = {{"", CLIENT}, {"https://id.test/token", ""}, {null, null}};
    for (var setting : settings) {
      var credentials = ServiceDocumentCredentials.of(setting[0], setting[1], this::countedSecret);
      assertTrue(credentials.forDocuments(tenant, facility).isEmpty());
      assertNothingSent(credentials);
    }
    assertEquals(0, secretReads.get());
  }

  @Test
  void withoutASecretThereIsNoCredentialAndNothingIsSent() {
    var credentials = ServiceDocumentCredentials.of("https://id.test/token", CLIENT, () -> "");
    assertTrue(credentials.forDocuments(tenant, facility).isEmpty());
    assertNothingSent(credentials);
  }

  @Test
  void anUnreachableIdentityProviderMeansNoCredentialAndNothingIsSent() {
    var credentials =
        ServiceDocumentCredentials.of("https://127.0.0.1:1/token", CLIENT, () -> "secret");
    assertTrue(credentials.forDocuments(tenant, facility).isEmpty());
    assertNothingSent(credentials);
  }

  @Test
  void aPlainHttpTokenEndpointIsRefusedAtStartup() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ServiceDocumentCredentials.of("http://id.test/token", CLIENT, () -> "secret"));
  }
}
