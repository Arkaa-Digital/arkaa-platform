package com.arkaa.licence.web;

import com.arkaa.licence.storage.EntitlementStore;
import java.time.Clock;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class EntitlementController {
  private static final Pattern MODULE = Pattern.compile("[A-Z][A-Z0-9]{1,19}");
  private final EntitlementStore store;
  private final Clock clock;

  public EntitlementController(EntitlementStore store, Clock clock) {
    this.store = store;
    this.clock = clock;
  }

  @GetMapping("/api/v1/entitlements/{moduleCode}")
  public ResponseEntity<?> entitlement(
      @AuthenticationPrincipal Jwt identity, @PathVariable("moduleCode") String module) {
    var tenant = verifiedTenant(identity);
    if (tenant == null) {
      return problem(HttpStatus.FORBIDDEN, "ENT-TENANT-SCOPE-REQUIRED");
    }
    if (!MODULE.matcher(module).matches()) {
      return problem(HttpStatus.BAD_REQUEST, "ENT-MODULE-INVALID");
    }
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(store.resolve(tenant, module, clock.instant()));
  }

  private static UUID verifiedTenant(Jwt identity) {
    if (identity == null
        || identity.getExpiresAt() == null
        || !"Bearer".equals(identity.getClaims().get("typ"))
        || !(identity.getClaims().get("tenant_id") instanceof String claim)) {
      return null;
    }
    try {
      var tenant = UUID.fromString(claim);
      return tenant.toString().equalsIgnoreCase(claim) ? tenant : null;
    } catch (IllegalArgumentException failure) {
      return null;
    }
  }

  private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String code) {
    var problem = ProblemDetail.forStatus(status);
    problem.setProperty("code", code);
    return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(problem);
  }
}
