package com.arkaa.auth.adapter.in.web;

import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import com.arkaa.auth.application.FacilityAssignments;
import com.arkaa.auth.application.FacilityRoleGrants;
import com.arkaa.auth.application.TenantAdministration;
import com.arkaa.auth.application.UserDirectory;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP adapter for the tenant user directory. The tenant and actor come only from the signed
 * session. Lists and reads need tenant-wide ADMIN.IDENTITY.READ; account actions need tenant-wide
 * ADMIN.IDENTITY.MANAGE (manage does not imply read). A user of another tenant answers 404, an
 * unavailable directory 503. Responses never carry credentials, session data or mobile numbers.
 */
@RestController
final class UserDirectoryController {
  private final UserDirectory directory;
  private final TenantAdministration administration;
  private final FacilityAssignments facilities;
  private final FacilityRoleGrants roles;

  UserDirectoryController(
      UserDirectory directory,
      TenantAdministration administration,
      FacilityAssignments facilities,
      FacilityRoleGrants roles) {
    this.directory = Objects.requireNonNull(directory);
    this.administration = Objects.requireNonNull(administration);
    this.facilities = Objects.requireNonNull(facilities);
    this.roles = Objects.requireNonNull(roles);
  }

  record UserBody(
      UUID id,
      String name,
      String username,
      String email,
      String mobile,
      boolean enabled,
      boolean locked,
      List<UUID> facilityIds,
      List<String> roles) {}

  record NewUserBody(
      String name,
      String username,
      String email,
      String mobile,
      List<UUID> facilityIds,
      List<String> roles) {}

  record PageBody(List<UserBody> items, int page, int size, long total) {}

  ResponseEntity<?> list(Jwt jwt, String q, String status, String page, String size) {
    return list(jwt, q, status, page, size, null, null);
  }

  ResponseEntity<?> list(
      Jwt jwt, String q, String status, String page, String size, String exportId) {
    return list(jwt, q, status, page, size, exportId, null);
  }

  /**
   * With {@code X-Export-Id} the page is served only after the audit check passes; a malformed,
   * foreign or unconfirmable export id, or one sent without a valid {@code X-Facility-Id}, answers
   * 403 with no rows (CORE-049).
   */
  @GetMapping("/api/v1/identity/users")
  ResponseEntity<?> list(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String page,
      @RequestParam(required = false) String size,
      @RequestHeader(name = "X-Export-Id", required = false) String exportId,
      @RequestHeader(name = "X-Facility-Id", required = false) String facilityId) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.READ)) {
      return denied();
    }
    UUID export = null;
    UUID facility = null;
    if (exportId != null) {
      try {
        export = UUID.fromString(exportId);
        facility = facilityId == null ? null : UUID.fromString(facilityId);
      } catch (IllegalArgumentException malformed) {
        return denied();
      }
    }
    UserDirectory.Query query;
    try {
      query = new UserDirectory.Query(q, status, number(page, 0), number(size, 20));
    } catch (IllegalArgumentException invalid) {
      return problem(
          HttpStatus.UNPROCESSABLE_CONTENT, "IDENTITY-USER-QUERY-INVALID", invalid.getMessage());
    }
    try {
      var result = directory.list(caller.tenant, caller.user, facility, query, export);
      return ok(
          new PageBody(
              result.items().stream().map(account -> body(caller.tenant, account)).toList(),
              result.page(),
              result.size(),
              result.total()));
    } catch (UserDirectory.ExportRefused refused) {
      return denied();
    } catch (UserDirectory.NarrowSearch narrow) {
      return problem(
          HttpStatus.UNPROCESSABLE_CONTENT, "IDENTITY-USER-QUERY-TOO-BROAD", narrow.getMessage());
    } catch (IdentityUnavailable unavailable) {
      return unavailable();
    }
  }

  @GetMapping("/api/v1/identity/users/{id}")
  ResponseEntity<?> read(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.READ)) {
      return denied();
    }
    var user = uuid(id);
    if (user == null) {
      return notFound();
    }
    try {
      return directory
          .find(caller.tenant, user)
          .<ResponseEntity<?>>map(account -> ok(body(caller.tenant, account)))
          .orElseGet(UserDirectoryController::notFound);
    } catch (IdentityUnavailable unavailable) {
      return unavailable();
    }
  }

  @PostMapping("/api/v1/identity/users")
  ResponseEntity<?> create(
      @AuthenticationPrincipal Jwt jwt, @RequestBody(required = false) NewUserBody body) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.MANAGE)) {
      return denied();
    }
    if (body == null || body.facilityIds() == null || body.roles() == null) {
      return invalid("Name, username, e-mail, facilities and roles must be given");
    }
    // Access is never granted at creation: facilities and roles are assigned in a separate
    // audited step, and the identity service keeps no mobile numbers.
    if (!body.facilityIds().isEmpty() || !body.roles().isEmpty()) {
      return invalid("Facilities and roles are assigned after the user is created");
    }
    if (body.mobile() != null) {
      return invalid("The identity service does not keep mobile numbers");
    }
    UserDirectory.NewUser user;
    try {
      user = new UserDirectory.NewUser(body.name(), body.username(), body.email());
    } catch (IllegalArgumentException refused) {
      return invalid(refused.getMessage());
    }
    try {
      var created = directory.create(caller.tenant, caller.user, user);
      return ResponseEntity.created(URI.create("/api/v1/identity/users/" + created.id()))
          .cacheControl(CacheControl.noStore())
          .body(body(caller.tenant, created));
    } catch (UserDirectory.UserExists exists) {
      return problem(HttpStatus.CONFLICT, "IDENTITY-USER-EXISTS", exists.getMessage());
    } catch (UserDirectory.CreatedIncomplete incomplete) {
      return problem(
          HttpStatus.SERVICE_UNAVAILABLE,
          "IDENTITY-USER-CREATED-INCOMPLETE",
          incomplete.getMessage());
    } catch (IdentityUnavailable unavailable) {
      return unavailable();
    }
  }

  @PostMapping("/api/v1/identity/users/{id}/password-reset")
  ResponseEntity<?> passwordReset(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
    return act(jwt, id, UserDirectory.Action.PASSWORD_RESET);
  }

  @PostMapping("/api/v1/identity/users/{id}/enable")
  ResponseEntity<?> enable(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
    return act(jwt, id, UserDirectory.Action.ENABLE);
  }

  @PostMapping("/api/v1/identity/users/{id}/disable")
  ResponseEntity<?> disable(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
    return act(jwt, id, UserDirectory.Action.DISABLE);
  }

  @PostMapping("/api/v1/identity/users/{id}/unlock")
  ResponseEntity<?> unlock(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
    return act(jwt, id, UserDirectory.Action.UNLOCK);
  }

  private ResponseEntity<?> act(Jwt jwt, String id, UserDirectory.Action action) {
    var caller = Caller.of(jwt);
    if (!allowed(caller, TenantAdministration.MANAGE)) {
      return denied();
    }
    var user = uuid(id);
    if (user == null) {
      return notFound();
    }
    try {
      directory.act(caller.tenant, caller.user, user, action);
      return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    } catch (UserDirectory.UserNotFound missing) {
      return notFound();
    } catch (UserDirectory.SelfDisableRefused refused) {
      return problem(HttpStatus.CONFLICT, "IDENTITY-SELF-DISABLE-REFUSED", refused.getMessage());
    } catch (UserDirectory.SessionsNotEnded notEnded) {
      return problem(
          HttpStatus.SERVICE_UNAVAILABLE, "IDENTITY-SESSIONS-NOT-ENDED", notEnded.getMessage());
    } catch (IdentityUnavailable unavailable) {
      return unavailable();
    }
  }

  private boolean allowed(Caller caller, String permission) {
    return caller != null && administration.holds(caller.tenant, caller.user, permission);
  }

  private UserBody body(UUID tenant, UserDirectory.Account account) {
    var assigned = List.copyOf(facilities.assigned(tenant, account.id()));
    var active = new TreeSet<String>();
    for (var facility : assigned) {
      active.addAll(roles.activeRoles(tenant, facility, account.id()));
    }
    return new UserBody(
        account.id(),
        account.name(),
        account.username(),
        account.email(),
        null,
        account.enabled(),
        account.locked(),
        assigned,
        List.copyOf(active));
  }

  private static int number(String value, int fallback) {
    if (value == null) {
      return fallback;
    }
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException("Page out of range");
    }
  }

  private static UUID uuid(String value) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException malformed) {
      return null;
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

  private static ResponseEntity<?> denied() {
    return problem(HttpStatus.FORBIDDEN, "IDENTITY-ACCESS-DENIED", null);
  }

  private static ResponseEntity<?> invalid(String detail) {
    return problem(HttpStatus.UNPROCESSABLE_CONTENT, "IDENTITY-USER-INVALID", detail);
  }

  private static ResponseEntity<?> notFound() {
    return problem(HttpStatus.NOT_FOUND, "IDENTITY-USER-NOT-FOUND", null);
  }

  private static ResponseEntity<?> unavailable() {
    return problem(
        HttpStatus.SERVICE_UNAVAILABLE,
        "IDENTITY-DIRECTORY-UNAVAILABLE",
        "The account directory is unavailable; nothing was changed");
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
