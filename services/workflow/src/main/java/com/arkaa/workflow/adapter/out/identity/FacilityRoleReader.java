package com.arkaa.workflow.adapter.out.identity;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

public final class FacilityRoleReader {
  private final RestClient client;

  public FacilityRoleReader(URI address) {
    var transport = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    var requests = new JdkClientHttpRequestFactory(transport);
    requests.setReadTimeout(Duration.ofSeconds(2));
    this.client = RestClient.builder().baseUrl(address.toString()).requestFactory(requests).build();
  }

  public Optional<Set<String>> confirmed(
      UUID tenant, UUID facility, String accessToken, String facilityToken) {
    if (facilityToken == null || facilityToken.isBlank()) {
      return Optional.empty();
    }
    try {
      var roles =
          client
              .get()
              .uri("/api/auth/v1/me/roles")
              .headers(headers -> headers.setBearerAuth(accessToken))
              .header("X-Facility-Token", facilityToken)
              .header("X-Tenant-Id", tenant.toString())
              .header("X-Facility-Id", facility.toString())
              .retrieve()
              .body(new ParameterizedTypeReference<List<String>>() {});
      if (roles == null || roles.stream().anyMatch(role -> role == null || role.isBlank())) {
        return Optional.empty();
      }
      return Optional.of(Set.copyOf(roles));
    } catch (RestClientException failure) {
      return Optional.empty();
    }
  }
}
