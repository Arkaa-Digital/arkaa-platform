package com.arkaa.auth.adapter.in.web;

import com.arkaa.auth.application.EffectivePermissions;
import com.arkaa.platform.security.RequestDataScope;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class EffectivePermissionController {
  private final EffectivePermissions permissions;

  public EffectivePermissionController(EffectivePermissions permissions) {
    this.permissions = permissions;
  }

  @GetMapping("/api/auth/v1/me/permissions")
  public ResponseEntity<?> current() {
    var scope = RequestDataScope.require();
    var result =
        permissions.resolve(
            scope.tenant().tenantId(), scope.facility().facilityId(), scope.actorId());
    if (result.isEmpty()) {
      var problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
      problem.setProperty("code", "SESSION-ACCESS-DENIED");
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .cacheControl(CacheControl.noStore())
          .contentType(MediaType.APPLICATION_PROBLEM_JSON)
          .body(problem);
    }
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(result.orElseThrow().stream().sorted().toList());
  }
}
