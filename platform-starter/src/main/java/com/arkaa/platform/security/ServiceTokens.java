package com.arkaa.platform.security;

import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import java.time.Duration;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Client-credentials tokens of calling services (standard 02 §10, CORE-045). Such a token names its
 * client, lives at most five minutes and carries no tenant, facility, user or patient data; the
 * tenant and facility of the call come from the request headers, and the client may perform only
 * the operations the receiving service allow-lists for it.
 */
final class ServiceTokens {
  static final Duration MAX_LIFETIME = Duration.ofMinutes(5);
  static final Pattern CLIENT = Pattern.compile("[a-z][a-z0-9-]{2,62}");
  private static final Set<String> CONTEXT_CLAIMS =
      Set.of("tenant_id", "facility_id", "department_id", "permissions", "patient_id");

  private ServiceTokens() {}

  /** A token naming a client and no tenant is a service token; anything else is a user token. */
  static boolean isServiceToken(Jwt jwt) {
    return jwt.hasClaim("client_id") && !jwt.hasClaim("tenant_id");
  }

  static OAuth2TokenValidatorResult validate(Jwt jwt) {
    var client = jwt.getClaims().get("client_id");
    if (!(client instanceof String id)
        || !CLIENT.matcher(id).matches()
        || !id.equals(jwt.getClaims().get("azp"))) {
      return invalid("Service token client does not match its authorised party");
    }
    if (jwt.getIssuedAt() == null
        || jwt.getExpiresAt() == null
        || Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()).compareTo(MAX_LIFETIME) > 0) {
      return invalid("Service tokens live at most five minutes");
    }
    if (CONTEXT_CLAIMS.stream().anyMatch(jwt::hasClaim)) {
      return invalid("Service tokens carry no tenant, user or patient data");
    }
    try {
      KeycloakClaims.id(jwt.getClaims().get("sub"));
    } catch (IllegalArgumentException failure) {
      return invalid("Service token subject is not a service account");
    }
    return OAuth2TokenValidatorResult.success();
  }

  /**
   * The data scope of a service call: the tenant and facility named by the request, the service
   * account as actor and only the allow-listed operations, at facility scope.
   */
  static RequestDataScope scope(
      Jwt jwt, String tenantHeader, String facilityHeader, ServiceClientAllowList allowList) {
    UUID tenant = header(tenantHeader);
    UUID facility = header(facilityHeader);
    var grants = new HashMap<String, RequestDataScope.Scope>();
    allowList
        .operations(client(jwt))
        .forEach(operation -> grants.put(operation, RequestDataScope.Scope.FACILITY));
    return new RequestDataScope(
        new TenantContext(tenant),
        new FacilityContext(facility),
        KeycloakClaims.id(jwt.getClaims().get("sub")),
        null,
        grants);
  }

  static String client(Jwt jwt) {
    return (String) jwt.getClaims().get("client_id");
  }

  private static UUID header(String value) {
    try {
      return KeycloakClaims.id(value);
    } catch (IllegalArgumentException failure) {
      throw new AccessDeniedException("A service call names its tenant and facility");
    }
  }

  private static OAuth2TokenValidatorResult invalid(String reason) {
    return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", reason, null));
  }
}
