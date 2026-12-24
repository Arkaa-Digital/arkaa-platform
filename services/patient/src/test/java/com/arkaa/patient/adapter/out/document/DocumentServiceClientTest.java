package com.arkaa.patient.adapter.out.document;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class DocumentServiceClientTest {
  private static final String BASE = "https://documents.test";
  private final UUID tenant = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
  private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

  private DocumentServiceClient client(Optional<String> credential) {
    return new DocumentServiceClient(builder.build(), (t, f) -> credential);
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
          () -> new DocumentServiceClient(URI.create(address), (t, f) -> Optional.of("x")));
    }
  }
}
