package com.arkaa.patient.adapter.out.document;

import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import com.arkaa.patient.application.RegistrationDocuments.Rendered;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.net.ssl.SSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * PAT-101: asks the document service (POST /api/document/v1/documents) to render a registration
 * document. Calls carry a service credential for the caller's tenant and facility, never the user's
 * token. The read timeout stays below the patient database statement and idle-in-transaction
 * timeouts, as the call runs inside the transaction holding the reprint lock. Any failure to obtain
 * a rendered document answers DOCUMENT_SERVICE_UNAVAILABLE, so nothing is recorded.
 */
public final class DocumentServiceClient {
  static final String PATH = "/api/document/v1/documents";
  private final RestClient client;
  private final String downloadHost;
  private final Credentials credentials;

  /** Signed service credential for one tenant and facility; empty when none can be issued. */
  @FunctionalInterface
  public interface Credentials {
    Optional<String> forDocuments(UUID tenant, UUID facility);
  }

  /** Fields are printed as given, so only masked identifiers may be passed. */
  public record Request(
      String templateCode,
      String language,
      String entityType,
      UUID entityId,
      UUID patientId,
      String documentNumber,
      String hospital,
      Map<String, String> fields) {
    public Request {
      fields = Map.copyOf(fields);
    }
  }

  /** Answered by the document service as 422: no active template for the facility or tenant. */
  public static final class TemplateMissing extends RuntimeException {
    public TemplateMissing() {
      super("DOCUMENT_TEMPLATE_MISSING");
    }
  }

  record Created(UUID documentId, URI downloadUrl) {}

  /**
   * @param downloadHost the only host a returned download link may point to (CORE-046); when blank,
   *     every link is refused and nothing is recorded
   */
  public DocumentServiceClient(URI address, String downloadHost, Credentials credentials) {
    this(address, downloadHost, credentials, null);
  }

  /**
   * @param trust the TLS context for calls to the document service, such as the compact runtime's
   *     internal certificate; {@code null} uses the runtime's default trust store
   */
  public DocumentServiceClient(
      URI address, String downloadHost, Credentials credentials, SSLContext trust) {
    this(secureClient(address, trust), downloadHost, credentials);
  }

  DocumentServiceClient(RestClient client, String downloadHost, Credentials credentials) {
    this.client = Objects.requireNonNull(client, "client");
    this.downloadHost = downloadHost == null ? "" : downloadHost.strip();
    this.credentials = Objects.requireNonNull(credentials, "credentials");
  }

  /**
   * A download link is accepted only over HTTPS on the configured host and port 443, without user
   * info.
   */
  boolean trustedLink(URI link) {
    return link != null
        && !downloadHost.isEmpty()
        && "https".equals(link.getScheme())
        && link.getUserInfo() == null
        && (link.getPort() == -1 || link.getPort() == 443)
        && link.getHost() != null
        && link.getHost().equalsIgnoreCase(downloadHost);
  }

  static RestClient secureClient(URI address, SSLContext trust) {
    if (address == null
        || !"https".equals(address.getScheme())
        || address.getHost() == null
        || address.getUserInfo() != null
        || address.getQuery() != null
        || address.getFragment() != null) {
      throw new IllegalArgumentException("A trusted HTTPS document service address is required");
    }
    var transport =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER);
    if (trust != null) {
      transport.sslContext(trust);
    }
    var requests = new JdkClientHttpRequestFactory(transport.build());
    requests.setReadTimeout(Duration.ofSeconds(5));
    return RestClient.builder().baseUrl(address.toString()).requestFactory(requests).build();
  }

  public Rendered generate(UUID tenant, UUID facility, UUID idempotencyKey, Request request) {
    var credential =
        credentials
            .forDocuments(tenant, facility)
            .filter(value -> !value.isBlank())
            .orElseThrow(DocumentServiceUnavailable::new);
    Created created;
    try {
      created =
          client
              .post()
              .uri(PATH)
              .headers(headers -> headers.setBearerAuth(credential))
              .header("Idempotency-Key", idempotencyKey.toString())
              .header("X-Tenant-Id", tenant.toString())
              .header("X-Facility-Id", facility.toString())
              .contentType(MediaType.APPLICATION_JSON)
              .body(request)
              .retrieve()
              .body(Created.class);
    } catch (RestClientResponseException refused) {
      if (refused.getStatusCode().isSameCodeAs(HttpStatus.UNPROCESSABLE_CONTENT)) {
        throw new TemplateMissing();
      }
      throw new DocumentServiceUnavailable();
    } catch (RestClientException failure) {
      throw new DocumentServiceUnavailable();
    }
    if (created == null || created.documentId() == null || !trustedLink(created.downloadUrl())) {
      throw new DocumentServiceUnavailable();
    }
    return new Rendered(created.documentId(), created.downloadUrl().toString());
  }
}
