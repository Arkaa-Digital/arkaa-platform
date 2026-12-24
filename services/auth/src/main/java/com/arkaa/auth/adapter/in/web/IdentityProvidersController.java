package com.arkaa.auth.adapter.in.web;

import com.arkaa.auth.application.IdentityProviders;
import com.arkaa.auth.application.TenantAdministration;
import com.arkaa.auth.domain.ClientSecret;
import com.arkaa.auth.domain.ProviderConfiguration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP adapter for the tenant single sign-on providers. The tenant and actor come only from the
 * signed session; listing needs tenant-wide ADMIN.IDENTITY.READ and every change needs
 * ADMIN.IDENTITY.MANAGE. Client secrets are accepted on create and never returned.
 */
@RestController
final class IdentityProvidersController {
  private static final String PATH = "/api/v1/identity/providers";

  private final IdentityProviders providers;
  private final TenantAdministration administration;

  IdentityProvidersController(IdentityProviders providers, TenantAdministration administration) {
    this.providers = Objects.requireNonNull(providers);
    this.administration = Objects.requireNonNull(administration);
  }

  record ProviderInput(
      String displayName,
      ProviderConfiguration.Type type,
      String issuer,
      String clientId,
      String clientSecret,
      List<String> allowedDomains,
      Boolean autoCreateUsers,
      String defaultRole) {
    @Override
    public String toString() {
      return "ProviderInput[" + displayName + ", " + type + ", " + issuer + "]";
    }
  }

  record ProviderBody(
      UUID id,
      String displayName,
      ProviderConfiguration.Type type,
      String issuer,
      String clientId,
      boolean clientSecretSet,
      List<String> allowedDomains,
      boolean autoCreateUsers,
      boolean enabled,
      boolean tested,
      String defaultRole) {
    static ProviderBody of(IdentityProviders.Provider value) {
      var config = value.configuration();
      return new ProviderBody(
          value.id(),
          config.displayName(),
          config.type(),
          config.issuer(),
          config.clientId(),
          config.clientSecretSet(),
          config.allowedDomains(),
          config.autoCreateUsers(),
          value.enabled(),
          value.tested(),
          config.defaultRole());
    }
  }

  @GetMapping(PATH)
  ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.READ)) {
      return denied();
    }
    return ok(providers.list(caller.tenant()).stream().map(ProviderBody::of).toList());
  }

  @PostMapping(PATH)
  ResponseEntity<?> create(
      @AuthenticationPrincipal Jwt jwt, @RequestBody(required = false) ProviderInput body) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.MANAGE)) {
      return denied();
    }
    if (body == null) {
      return problem(HttpStatus.UNPROCESSABLE_CONTENT, "IDENTITY-PROVIDER-INVALID", null);
    }
    return run(
        HttpStatus.CREATED,
        () ->
            ProviderBody.of(
                providers.create(
                    caller.tenant(),
                    caller.user(),
                    configuration(body),
                    ClientSecret.of(body.clientSecret()))));
  }

  @PutMapping(PATH + "/{id}")
  ResponseEntity<?> update(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable("id") UUID id,
      @RequestBody(required = false) ProviderInput body) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.MANAGE)) {
      return denied();
    }
    if (body == null) {
      return problem(HttpStatus.UNPROCESSABLE_CONTENT, "IDENTITY-PROVIDER-INVALID", null);
    }
    return run(
        HttpStatus.OK,
        () -> {
          var secret = body.clientSecret() == null ? null : ClientSecret.of(body.clientSecret());
          return ProviderBody.of(
              providers.update(caller.tenant(), caller.user(), id, configuration(body), secret));
        });
  }

  private static ProviderConfiguration configuration(ProviderInput body) {
    return new ProviderConfiguration(
        body.displayName(),
        body.type(),
        body.issuer(),
        body.clientId(),
        false,
        body.allowedDomains(),
        Boolean.TRUE.equals(body.autoCreateUsers()),
        body.defaultRole());
  }

  @PostMapping(PATH + "/{id}/test")
  ResponseEntity<?> test(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") UUID id) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.MANAGE)) {
      return denied();
    }
    return run(
        HttpStatus.OK,
        () -> {
          if (!providers.test(caller.tenant(), caller.user(), id)) {
            throw new IllegalArgumentException(
                "The discovery document or metadata could not be read from a public address");
          }
          return current(caller.tenant(), id);
        });
  }

  @PostMapping(PATH + "/{id}/enable")
  ResponseEntity<?> enable(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") UUID id) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.MANAGE)) {
      return denied();
    }
    return run(
        HttpStatus.OK, () -> ProviderBody.of(providers.enable(caller.tenant(), caller.user(), id)));
  }

  @PostMapping(PATH + "/{id}/disable")
  ResponseEntity<?> disable(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") UUID id) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.MANAGE)) {
      return denied();
    }
    return run(
        HttpStatus.OK,
        () -> ProviderBody.of(providers.disable(caller.tenant(), caller.user(), id)));
  }

  @DeleteMapping(PATH + "/{id}")
  ResponseEntity<?> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") UUID id) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.MANAGE)) {
      return denied();
    }
    return run(
        HttpStatus.NO_CONTENT,
        () -> {
          providers.delete(caller.tenant(), caller.user(), id);
          return null;
        });
  }

  private ProviderBody current(UUID tenant, UUID id) {
    return providers.list(tenant).stream()
        .filter(provider -> provider.id().equals(id))
        .findFirst()
        .map(ProviderBody::of)
        .orElseThrow(IdentityProviders.NotFound::new);
  }

  private boolean allowed(Caller caller, String permission) {
    return caller != null && administration.holds(caller.tenant(), caller.user(), permission);
  }

  private static ResponseEntity<?> run(HttpStatus success, Supplier<Object> action) {
    try {
      var body = action.get();
      return body == null
          ? ResponseEntity.status(success).cacheControl(CacheControl.noStore()).build()
          : ResponseEntity.status(success).cacheControl(CacheControl.noStore()).body(body);
    } catch (IdentityProviders.NotFound missing) {
      return problem(HttpStatus.NOT_FOUND, "IDENTITY-PROVIDER-NOT-FOUND", null);
    } catch (IdentityProviders.SecretsUnavailable unavailable) {
      return problem(
          HttpStatus.SERVICE_UNAVAILABLE,
          "IDENTITY-PROVIDER-SECRETS-UNAVAILABLE",
          unavailable.getMessage());
    } catch (IdentityProviders.NotTested untested) {
      return problem(
          HttpStatus.UNPROCESSABLE_CONTENT, "IDENTITY-PROVIDER-NOT-TESTED", untested.getMessage());
    } catch (IllegalArgumentException | IllegalStateException refused) {
      return problem(
          HttpStatus.UNPROCESSABLE_CONTENT, "IDENTITY-PROVIDER-REFUSED", refused.getMessage());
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

  private static ResponseEntity<?> denied() {
    return problem(HttpStatus.FORBIDDEN, "IDENTITY-ACCESS-DENIED", null);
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
