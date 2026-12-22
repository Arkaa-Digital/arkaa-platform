package com.arkaa.compact.session.adapter.in.web;

import com.arkaa.compact.runtime.CompactServiceController;
import com.arkaa.compact.session.application.SessionLookup;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
final class SessionController {
  private final SessionLookup sessions;

  private final ObjectProvider<CompactServiceController> routes;

  SessionController(SessionLookup sessions, ObjectProvider<CompactServiceController> routes) {
    this.sessions = sessions;
    this.routes = routes;
  }

  @GetMapping("/api/v1/me")
  ResponseEntity<?> session(@AuthenticationPrincipal Jwt identity, HttpServletRequest request) {
    var service = routes.getIfAvailable();
    if (service != null && service.servesIdentity()) {
      return service.identitySession(request);
    }
    var tenant = UUID.fromString(Objects.requireNonNull(identity.getClaimAsString("tenant_id")));
    var user = UUID.fromString(Objects.requireNonNull(identity.getSubject()));
    var session = sessions.find(tenant, user);
    if (session.isEmpty()) {
      var problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
      problem.setProperty("code", "SESSION-ACCESS-DENIED");
      return ResponseEntity.status(HttpStatus.FORBIDDEN)
          .cacheControl(CacheControl.noStore())
          .contentType(MediaType.APPLICATION_PROBLEM_JSON)
          .body(problem);
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(session.get());
  }
}
