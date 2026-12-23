package com.arkaa.auth.adapter.in.web;

import com.arkaa.auth.application.IdentitySettings;
import com.arkaa.auth.application.TenantAdministration;
import com.arkaa.auth.domain.PasswordPolicy;
import com.arkaa.auth.domain.SignInOptions;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * HTTP adapter for the tenant sign-in settings. The tenant and actor come only from the signed
 * session; reading needs tenant-wide ADMIN.IDENTITY.READ and changing needs ADMIN.IDENTITY.MANAGE.
 * It is registered with its routes once the audit adapter is wired, so no route is served before
 * every change can be audited.
 */
final class IdentitySettingsController {
  private final IdentitySettings settings;
  private final TenantAdministration administration;

  IdentitySettingsController(IdentitySettings settings, TenantAdministration administration) {
    this.settings = Objects.requireNonNull(settings);
    this.administration = Objects.requireNonNull(administration);
  }

  record SettingsBody(
      Boolean ssoEnabled,
      Boolean localLoginEnabled,
      PasswordPolicy passwordPolicy,
      Integer sessionIdleTimeoutMinutes) {
    static SettingsBody of(IdentitySettings.Settings value) {
      return new SettingsBody(
          value.signIn().ssoEnabled(),
          value.signIn().localLoginEnabled(),
          value.passwordPolicy(),
          value.sessionIdleTimeoutMinutes());
    }
  }

  ResponseEntity<?> read(Jwt jwt) {
    var caller = Caller.of(jwt);
    if (caller == null
        || !administration.holds(caller.tenant, caller.user, TenantAdministration.READ)) {
      return problem(HttpStatus.FORBIDDEN, "IDENTITY-ACCESS-DENIED", null);
    }
    return ok(SettingsBody.of(settings.read(caller.tenant)));
  }

  ResponseEntity<?> update(Jwt jwt, SettingsBody body) {
    var caller = Caller.of(jwt);
    if (caller == null
        || !administration.holds(caller.tenant, caller.user, TenantAdministration.MANAGE)) {
      return problem(HttpStatus.FORBIDDEN, "IDENTITY-ACCESS-DENIED", null);
    }
    if (body == null || body.ssoEnabled() == null || body.localLoginEnabled() == null) {
      return problem(
          HttpStatus.BAD_REQUEST,
          "IDENTITY-SETTINGS-INVALID",
          "Single sign-on and local login must both be given");
    }
    var current = settings.read(caller.tenant);
    try {
      var change =
          new IdentitySettings.Settings(
              new SignInOptions.Settings(body.ssoEnabled(), body.localLoginEnabled()),
              Objects.requireNonNullElse(body.passwordPolicy(), current.passwordPolicy()),
              Objects.requireNonNullElse(
                  body.sessionIdleTimeoutMinutes(), current.sessionIdleTimeoutMinutes()));
      return ok(SettingsBody.of(settings.update(caller.tenant, caller.user, change)));
    } catch (IllegalArgumentException refused) {
      return problem(
          HttpStatus.UNPROCESSABLE_CONTENT, "IDENTITY-SETTINGS-REFUSED", refused.getMessage());
    }
  }

  private record Caller(UUID tenant, UUID user) {
    static Caller of(Jwt jwt) {
      if (jwt == null) {
        return null;
      }
      String tenant = jwt.getClaimAsString("tenant_id");
      String subject = jwt.getSubject();
      if (tenant == null || subject == null) {
        return null;
      }
      try {
        return new Caller(UUID.fromString(tenant), UUID.fromString(subject));
      } catch (IllegalArgumentException malformed) {
        return null;
      }
    }
  }

  private static ResponseEntity<?> ok(Object body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
  }

  private static ResponseEntity<?> problem(HttpStatus status, String code, String detail) {
    var problem = ProblemDetail.forStatus(status);
    problem.setProperty("code", code);
    if (detail != null) {
      problem.setDetail(detail);
    }
    return ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }
}
