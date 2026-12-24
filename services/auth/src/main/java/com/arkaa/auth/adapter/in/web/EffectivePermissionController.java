package com.arkaa.auth.adapter.in.web;

import com.arkaa.auth.application.EffectivePermissions;
import com.arkaa.auth.application.FacilityAssignments;
import com.arkaa.auth.application.FacilityLabels;
import com.arkaa.auth.application.FacilityRoleGrants;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
final class EffectivePermissionController {
  private final EffectivePermissions permissions;
  private final FacilityAssignments assignments;
  private final FacilityRoleGrants grants;
  private final FacilityTokens tokens;
  private final FacilityLabels labels;

  EffectivePermissionController(
      EffectivePermissions permissions,
      FacilityAssignments assignments,
      FacilityRoleGrants grants,
      FacilityTokens tokens,
      FacilityLabels labels) {
    this.permissions = permissions;
    this.assignments = assignments;
    this.grants = grants;
    this.tokens = tokens;
    this.labels = labels;
  }

  @GetMapping("/api/v1/me")
  ResponseEntity<?> bootstrap(@AuthenticationPrincipal Jwt jwt) {
    var tenant = tenant(jwt);
    var user = UUID.fromString(Objects.requireNonNull(jwt.getSubject()));
    var facilities = available(tenant, user);
    if (facilities.isEmpty() || !permissions.identityEnabled(tenant, user)) return denied();
    return ok(
        Map.of(
            "user",
                Map.of(
                    "id",
                    user,
                    "displayName",
                    Objects.requireNonNullElse(jwt.getClaimAsString("name"), user.toString())),
            "tenant",
                Map.of(
                    "id",
                    tenant,
                    "name",
                    Objects.requireNonNullElse(
                        jwt.getClaimAsString("tenant_name"), tenant.toString())),
            "facilities",
                facilities.entrySet().stream()
                    .map(entry -> Map.of("id", entry.getKey(), "name", entry.getValue()))
                    .toList(),
            "permissions", List.of(),
            "licensedModules",
                Objects.requireNonNullElse(
                    jwt.getClaimAsStringList("licensed_modules"), List.of())));
  }

  record Selection(UUID facilityId) {}

  @PostMapping("/api/auth/v1/me/facility")
  ResponseEntity<?> select(@AuthenticationPrincipal Jwt jwt, @RequestBody Selection selection) {
    var tenant = tenant(jwt);
    var user = UUID.fromString(Objects.requireNonNull(jwt.getSubject()));
    if (selection.facilityId() == null
        || !available(tenant, user).containsKey(selection.facilityId())
        || !permissions.identityEnabled(tenant, user)
        || tokens.expired(jwt)) return denied();
    return ok(Map.of("facilityToken", tokens.issue(jwt, selection.facilityId())));
  }

  @GetMapping("/api/auth/v1/me/permissions")
  ResponseEntity<?> current(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("X-Tenant-Id") UUID tenant,
      @RequestHeader("X-Facility-Id") UUID facility,
      @RequestHeader(value = "X-Facility-Token", required = false) String token) {
    if (!tenant(jwt).equals(tenant) || !tokens.matches(token, jwt, facility)) return denied();
    var result =
        permissions.resolve(
            tenant, facility, UUID.fromString(Objects.requireNonNull(jwt.getSubject())));
    if (result.isEmpty()) return denied();
    return ok(result.orElseThrow().stream().sorted().toList());
  }

  @GetMapping("/api/auth/v1/me/roles")
  ResponseEntity<?> roles(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("X-Tenant-Id") UUID tenant,
      @RequestHeader("X-Facility-Id") UUID facility,
      @RequestHeader(value = "X-Facility-Token", required = false) String token) {
    if (!tenant(jwt).equals(tenant) || !tokens.matches(token, jwt, facility)) return denied();
    var user = UUID.fromString(Objects.requireNonNull(jwt.getSubject()));
    if (!permissions.identityEnabled(tenant, user)) return denied();
    var roles = grants.activeRoles(tenant, facility, user);
    return roles.isEmpty() ? denied() : ok(roles);
  }

  /**
   * Assigned facilities with their names, in assignment order. A facility whose label says it is
   * deactivated is left out; one without a label keeps its ID as the name.
   */
  private Map<UUID, String> available(UUID tenant, UUID user) {
    var assigned = assignments.assigned(tenant, user);
    var known =
        assigned.isEmpty() ? Map.<UUID, FacilityLabels.Label>of() : labels.labels(tenant, assigned);
    var result = new LinkedHashMap<UUID, String>();
    for (var id : assigned) {
      var label = known.get(id);
      if (label == null) result.put(id, id.toString());
      else if (label.active()) result.put(id, label.name());
    }
    return result;
  }

  private static UUID tenant(Jwt jwt) {
    return UUID.fromString(Objects.requireNonNull(jwt.getClaimAsString("tenant_id")));
  }

  private static ResponseEntity<?> ok(Object body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
  }

  private static ResponseEntity<?> denied() {
    var problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
    problem.setProperty("code", "SESSION-ACCESS-DENIED");
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }
}
