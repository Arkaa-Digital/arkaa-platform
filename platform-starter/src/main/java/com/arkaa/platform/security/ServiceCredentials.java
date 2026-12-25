package com.arkaa.platform.security;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Calling side of service credentials (standard 02 §10, CORE-045): obtains a client-credentials
 * token for one confidential client from the identity provider and reuses it until 30 seconds
 * before it expires. A token is never reused for longer than {@link ServiceTokens#MAX_LIFETIME}.
 * Any failure (unreachable provider, refused client, malformed answer, missing secret) yields no
 * token, so the caller refuses its call; the secret and the token are never logged.
 */
public final class ServiceCredentials {
  static final Duration EARLY_RENEWAL = Duration.ofSeconds(30);
  private final RestClient client;
  private final URI tokenEndpoint;
  private final String clientId;
  private final Supplier<String> secret;
  private final Clock clock;
  private String token;
  private Instant renewAt = Instant.MIN;

  /**
   * @param tokenEndpoint HTTPS token endpoint of the realm
   * @param clientId the calling service's confidential client
   * @param secret read from the secret store on every renewal, never cached here
   */
  public ServiceCredentials(URI tokenEndpoint, String clientId, Supplier<String> secret) {
    this(secureClient(tokenEndpoint), tokenEndpoint, clientId, secret, Clock.systemUTC());
  }

  ServiceCredentials(
      RestClient client, URI tokenEndpoint, String clientId, Supplier<String> secret, Clock clock) {
    this.client = Objects.requireNonNull(client, "client");
    this.tokenEndpoint = Objects.requireNonNull(tokenEndpoint, "tokenEndpoint");
    if (clientId == null || !ServiceTokens.CLIENT.matcher(clientId).matches()) {
      throw new IllegalArgumentException("A service client id is required");
    }
    this.clientId = clientId;
    this.secret = Objects.requireNonNull(secret, "secret");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  static RestClient secureClient(URI address) {
    if (address == null
        || !"https".equals(address.getScheme())
        || address.getHost() == null
        || address.getUserInfo() != null
        || address.getQuery() != null
        || address.getFragment() != null) {
      throw new IllegalArgumentException("A trusted HTTPS token endpoint is required");
    }
    var transport =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    var requests = new JdkClientHttpRequestFactory(transport);
    requests.setReadTimeout(Duration.ofSeconds(3));
    return RestClient.builder().requestFactory(requests).build();
  }

  /** A current service token, or empty when none can be obtained. */
  public synchronized Optional<String> token() {
    var now = clock.instant();
    if (token != null && now.isBefore(renewAt)) {
      return Optional.of(token);
    }
    token = null;
    renewAt = Instant.MIN;
    try {
      var issued = issue();
      if (issued.isEmpty()) {
        return Optional.empty();
      }
      var lifetime = issued.get().lifetime();
      if (lifetime.compareTo(ServiceTokens.MAX_LIFETIME) > 0) {
        lifetime = ServiceTokens.MAX_LIFETIME;
      }
      token = issued.get().value();
      renewAt = now.plus(lifetime).minus(EARLY_RENEWAL);
      return Optional.of(token);
    } catch (RuntimeException failure) {
      return Optional.empty();
    }
  }

  private record Issued(String value, Duration lifetime) {}

  /** Client id and secret are form-encoded before Basic authentication (RFC 6749, 2.3.1). */
  private static String formEncoded(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private Optional<Issued> issue() {
    var key = secret.get();
    if (key == null || key.isBlank()) {
      return Optional.empty();
    }
    var form = new LinkedMultiValueMap<String, String>();
    form.add("grant_type", "client_credentials");
    var answer =
        client
            .post()
            .uri(tokenEndpoint)
            .headers(headers -> headers.setBasicAuth(formEncoded(clientId), formEncoded(key)))
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(form)
            .retrieve()
            .body(JsonNode.class);
    if (answer == null
        || !answer.path("access_token").isString()
        || answer.path("access_token").asString().isBlank()
        || !"bearer".equalsIgnoreCase(answer.path("token_type").asString(""))
        || !answer.path("expires_in").isIntegralNumber()) {
      return Optional.empty();
    }
    var seconds = answer.path("expires_in").asLong();
    if (seconds <= EARLY_RENEWAL.toSeconds()) {
      return Optional.empty();
    }
    return Optional.of(
        new Issued(answer.path("access_token").asString(), Duration.ofSeconds(seconds)));
  }
}
