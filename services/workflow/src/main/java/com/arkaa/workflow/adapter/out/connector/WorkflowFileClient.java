package com.arkaa.workflow.adapter.out.connector;

import com.arkaa.workflow.application.PipelineRunStore.Scope;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Sends export requests to the configured tenant file service. */
public final class WorkflowFileClient implements TenantFileExportAdapter.FileService {
  private final RestClient client;
  private final WorkerCredentials credentials;

  public WorkflowFileClient(URI address, WorkerCredentials credentials) {
    this(secureClient(address), credentials);
  }

  WorkflowFileClient(RestClient client, WorkerCredentials credentials) {
    this.client = Objects.requireNonNull(client, "client");
    this.credentials = Objects.requireNonNull(credentials, "credentials");
  }

  private static RestClient secureClient(URI address) {
    if (address == null
        || !"https".equals(address.getScheme())
        || address.getHost() == null
        || address.getUserInfo() != null
        || address.getQuery() != null
        || address.getFragment() != null) {
      throw new IllegalArgumentException("A trusted HTTPS file service address is required");
    }
    var transport =
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    var requests = new JdkClientHttpRequestFactory(transport);
    requests.setReadTimeout(Duration.ofSeconds(10));
    return RestClient.builder().baseUrl(address.toString()).requestFactory(requests).build();
  }

  @Override
  public UUID store(TenantFileExportAdapter.Request request) {
    var credential =
        credentials
            .forExport(request.scope(), request.run(), request.step())
            .filter(value -> !value.isBlank())
            .orElseThrow(() -> new SecurityException("Signed worker export scope is unavailable"));
    var receipt =
        client
            .put()
            .uri("/api/file/v1/workflow-exports/{run}/{step}", request.run(), request.step())
            .headers(headers -> headers.setBearerAuth(credential))
            .header("X-Tenant-Id", request.scope().tenantId().toString())
            .header("X-Facility-Id", request.scope().facilityId().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .body(request.payload())
            .retrieve()
            .body(Receipt.class);
    if (receipt == null || receipt.fileId() == null) {
      throw new IllegalStateException("File service did not confirm the workflow export");
    }
    return receipt.fileId();
  }

  public record Receipt(UUID fileId) {}

  @FunctionalInterface
  public interface WorkerCredentials {
    Optional<String> forExport(Scope scope, UUID run, int step);
  }
}
