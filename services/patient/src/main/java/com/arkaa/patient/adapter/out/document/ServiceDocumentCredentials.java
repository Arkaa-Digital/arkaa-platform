package com.arkaa.patient.adapter.out.document;

import com.arkaa.platform.security.ServiceCredentials;
import java.net.URI;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * CORE-045: the patient service's credential for the document service. A client-credentials token
 * of the patient service's own client, reused until 30 s before it expires; it names no tenant,
 * facility, user or patient, which travel only in the request headers. Without a configured token
 * endpoint and client there is no credential, so every print answers DOCUMENT_SERVICE_UNAVAILABLE
 * and records nothing.
 */
public final class ServiceDocumentCredentials {
  private ServiceDocumentCredentials() {}

  /**
   * @param tokenEndpoint HTTPS token endpoint of the realm, blank when not configured
   * @param clientId the patient service's confidential client, blank when not configured
   * @param secret read from the secret settings on every renewal
   */
  public static DocumentServiceClient.Credentials of(
      String tokenEndpoint, String clientId, Supplier<String> secret) {
    if (blank(tokenEndpoint) || blank(clientId)) {
      return (tenant, facility) -> Optional.empty();
    }
    var tokens = new ServiceCredentials(URI.create(tokenEndpoint), clientId, secret);
    return (tenant, facility) -> tokens.token();
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }
}
