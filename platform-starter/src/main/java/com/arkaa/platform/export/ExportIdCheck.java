package com.arkaa.platform.export;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.net.ssl.SSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Serving side of an export (CORE-049): before a list page that carries {@code X-Export-Id} is
 * served, the audit service is asked whether the export id belongs to this user, tenant and entity
 * type and is still within its window. The call carries a service credential, never the user's
 * token. Anything but a clear 204 answer, including a missing credential, a refusal, a timeout or
 * an unreachable audit service, refuses the page (fail closed).
 */
public final class ExportIdCheck {
  /** Request header naming the export a list page is served for. */
  public static final String HEADER = "X-Export-Id";

  static final String PATH = "/api/v1/audit/exports/{exportId}/check";
  private final RestClient client;
  private final Supplier<Optional<String>> credential;

  /** Body of the audit check: the user served and the entity type listed. */
  public record Request(UUID userId, String entityType) {}

  /**
   * @param audit HTTPS address of the audit service
   * @param credential a current service token, empty when none can be obtained
   * @param trust TLS context for the audit service; {@code null} uses the default trust store
   */
  public ExportIdCheck(URI audit, Supplier<Optional<String>> credential, SSLContext trust) {
    this(secureClient(audit, trust), credential);
  }

  ExportIdCheck(RestClient client, Supplier<Optional<String>> credential) {
    this.client = Objects.requireNonNull(client, "client");
    this.credential = Objects.requireNonNull(credential, "credential");
  }

  static RestClient secureClient(URI address, SSLContext trust) {
    if (address == null
        || !"https".equals(address.getScheme())
        || address.getHost() == null
        || address.getUserInfo() != null
        || address.getQuery() != null
        || address.getFragment() != null) {
      throw new IllegalArgumentException("A trusted HTTPS audit service address is required");
    }
    var transport =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER);
    if (trust != null) {
      transport.sslContext(trust);
    }
    var requests = new JdkClientHttpRequestFactory(transport.build());
    requests.setReadTimeout(Duration.ofSeconds(3));
    return RestClient.builder().baseUrl(address.toString()).requestFactory(requests).build();
  }

  /**
   * The export id of a request, empty when the header is absent.
   *
   * @throws IllegalArgumentException when the header is present but not a UUID
   */
  public static Optional<UUID> header(String value) {
    if (value == null) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(value.strip()));
  }

  /** True only when the audit service confirms the export id for this user and entity type. */
  public boolean permits(
      UUID tenant, UUID facility, UUID exportId, UUID userId, String entityType) {
    if (tenant == null
        || exportId == null
        || userId == null
        || entityType == null
        || entityType.isBlank()) {
      return false;
    }
    Optional<String> token;
    try {
      token = credential.get().filter(value -> !value.isBlank());
    } catch (RuntimeException failure) {
      return false;
    }
    if (token.isEmpty()) {
      return false;
    }
    try {
      var answer =
          client
              .post()
              .uri(PATH, exportId)
              .headers(headers -> {
                headers.setBearerAuth(token.get());
                headers.set("X-Tenant-Id", tenant.toString());
                if (facility != null) {
                  headers.set("X-Facility-Id", facility.toString());
                }
              })
              .contentType(MediaType.APPLICATION_JSON)
              .body(new Request(userId, entityType))
              .retrieve()
              .toBodilessEntity();
      return answer.getStatusCode().isSameCodeAs(HttpStatus.NO_CONTENT);
    } catch (RuntimeException failure) {
      return false;
    }
  }
}
