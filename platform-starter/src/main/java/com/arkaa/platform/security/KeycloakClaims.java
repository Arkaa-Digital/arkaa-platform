package com.arkaa.platform.security;

import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.jwt.Jwt;

final class KeycloakClaims {
  static final Pattern PERMISSION = Pattern.compile("[A-Z][A-Z0-9_-]*(\\.[A-Z][A-Z0-9_-]*){2}");

  private KeycloakClaims() {}

  static RequestDataScope read(Jwt token) {
    var claims = token.getClaims();
    var department = claims.get("department_id");
    return new RequestDataScope(
        new TenantContext(id(claims.get("tenant_id"))),
        new FacilityContext(id(claims.get("facility_id"))),
        id(claims.get("sub")),
        department == null ? null : id(department),
        permissions(claims.get("permissions")));
  }

  static UUID id(Object raw) {
    if (!(raw instanceof String text)) {
      throw new IllegalArgumentException("Expected a UUID claim");
    }
    UUID value = UUID.fromString(text);
    if (!value.toString().equalsIgnoreCase(text)) {
      throw new IllegalArgumentException("Expected a canonical UUID claim");
    }
    return value;
  }

  private static Map<String, RequestDataScope.Scope> permissions(Object raw) {
    if (raw == null) {
      return Map.of();
    }
    if (!(raw instanceof Map<?, ?> claims)) {
      throw new IllegalArgumentException("Expected a permission map claim");
    }
    var grants = new HashMap<String, RequestDataScope.Scope>();
    claims.forEach(
        (key, value) -> {
          if (!(key instanceof String permission)
              || !PERMISSION.matcher(permission).matches()
              || permission.startsWith("SA.")
              || !(value instanceof String scope)) {
            throw new IllegalArgumentException("Invalid tenant permission claim");
          }
          grants.put(permission, RequestDataScope.Scope.valueOf(scope));
        });
    return grants;
  }
}
