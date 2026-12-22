package com.arkaa.practitioner.adapter.in.web;

import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.practitioner.application.PractitionerRegistry;
import com.arkaa.practitioner.application.PractitionerRepository.Assignment;
import com.arkaa.practitioner.application.PractitionerRepository.Profile;
import com.arkaa.practitioner.domain.PractitionerInput;
import com.arkaa.practitioner.domain.PractitionerInput.Engagement;
import com.arkaa.practitioner.domain.PractitionerInput.Type;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/practitioners")
public class PractitionerController {
  private final PractitionerRegistry registry;

  PractitionerController(PractitionerRegistry registry) {
    this.registry = registry;
  }

  @GetMapping("/{id}")
  ResponseEntity<ProfileView> find(@PathVariable UUID id) {
    var scope = requireTenantPermission("PRC.S01.VIEW");
    return registry
        .find(scope.tenant().tenantId(), id)
        .map(profile ->
            ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .eTag(tag(profile))
                .body(ProfileView.from(profile)))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @PostMapping
  ResponseEntity<ProfileView> register(
      @RequestHeader("Idempotency-Key") UUID request, @RequestBody PractitionerInput input) {
    var scope = requireTenantPermission("PRC.S02.CREATE");
    var profile = registry.register(scope.tenant().tenantId(), scope.actorId(), request, input);
    return ResponseEntity.created(URI.create("/api/v1/practitioners/" + profile.id()))
        .cacheControl(CacheControl.noStore())
        .eTag(tag(profile))
        .body(ProfileView.from(profile));
  }

  @ExceptionHandler({DuplicateKeyException.class, PractitionerRegistry.RequestConflict.class})
  ProblemDetail conflictingRequest() {
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.CONFLICT, "Practitioner request conflicts with an existing record");
  }

  private static RequestDataScope requireTenantPermission(String permission) {
    var scope = RequestDataScope.require();
    if (scope.permissions().get(permission) != RequestDataScope.Scope.TENANT) {
      throw new AccessDeniedException("Practitioner registry permission required");
    }
    return scope;
  }

  private static String tag(Profile profile) {
    return "\"" + profile.version() + "\"";
  }

  record ProfileView(
      UUID id,
      Type practitionerType,
      String fullName,
      String mobile,
      Engagement engagementType,
      String council,
      String registrationNumber,
      LocalDate registrationValidThrough,
      String status,
      long version) {
    static ProfileView from(Profile profile) {
      var input = profile.details();
      return new ProfileView(
          profile.id(),
          input.practitionerType(),
          input.fullName(),
          input.mobile(),
          input.engagementType(),
          input.council(),
          input.registrationNumber(),
          input.registrationValidThrough(),
          profile.status(),
          profile.version());
    }
  }

  @GetMapping("/{id}/facilities")
  ResponseEntity<List<Assignment>> assignments(@PathVariable UUID id) {
    var scope = requireTenantPermission("PRC.S01.VIEW");
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(registry.assignments(scope.tenant().tenantId(), id));
  }

  @PostMapping("/{id}/facilities")
  ResponseEntity<ProblemDetail> assign(@PathVariable UUID id, @RequestBody Assignment assignment) {
    var scope = requireTenantPermission("PRC.S02.EDIT");
    if (registry.assign(scope.tenant().tenantId(), scope.actorId(), id, assignment)) {
      return ResponseEntity.noContent().build();
    }
    var problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.UNPROCESSABLE_CONTENT,
            "Cannot verify this assignment. Check the facility, department, approval, dates and requested privileges.");
    problem.setProperty("code", "PRC-ASSIGNMENT-UNVERIFIED");
    return ResponseEntity.status(problem.getStatus())
        .cacheControl(CacheControl.noStore())
        .body(problem);
  }
}
