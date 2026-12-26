package com.arkaa.organisation.adapter.in.web;

import com.arkaa.organisation.application.Organisation;
import com.arkaa.organisation.application.Organisation.Facility;
import com.arkaa.organisation.application.Organisation.FacilityInput;
import com.arkaa.organisation.application.Organisation.Profile;
import com.arkaa.organisation.application.Organisation.ProfileInput;
import com.arkaa.organisation.application.OrganisationAdministration;
import com.arkaa.platform.export.ExportIdCheck;
import com.arkaa.platform.security.RequestDataScope;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/organisation/v1")
public class OrganisationController {
  private static final String PROFILE = "TEN.PROFILE.EDIT";
  private static final String FACILITY = "TEN.FACILITY.MANAGE";
  private static final int LIMIT = 200;
  private final OrganisationAdministration organisation;

  OrganisationController(OrganisationAdministration organisation) {
    this.organisation = organisation;
  }

  @GetMapping("/profile")
  public ResponseEntity<ProfileView> profile() {
    requireTenant(PROFILE);
    var profile = organisation.profile().orElseThrow(OrganisationController::missing);
    return ResponseEntity.ok().eTag(tag(profile.version())).body(ProfileView.of(profile));
  }

  @PutMapping("/profile")
  public ResponseEntity<ProfileView> updateProfile(
      @RequestBody ProfileInput input, @RequestHeader("If-Match") String match) {
    requireTenant(PROFILE);
    var profile =
        organisation
            .updateProfile(input, version(match))
            .orElseThrow(OrganisationController::missing);
    return ResponseEntity.ok().eTag(tag(profile.version())).body(ProfileView.of(profile));
  }

  @GetMapping("/facilities")
  public FacilityPage search(
      @RequestParam(defaultValue = "") String search,
      @RequestParam(defaultValue = "") String cursor,
      @RequestHeader(value = ExportIdCheck.HEADER, required = false) String exportId) {
    requireTenant(FACILITY);
    var scope = RequestDataScope.require();
    var rows =
        organisation.search(
            search,
            cursor,
            ExportIdCheck.header(exportId).orElse(null),
            scope.facility() == null ? null : scope.facility().facilityId());
    boolean more = rows.size() > LIMIT;
    return new FacilityPage(
        rows.stream().limit(LIMIT).map(FacilityView::of).toList(),
        more ? rows.get(LIMIT - 1).fields().code() : null);
  }

  @GetMapping("/facilities/{id}")
  public ResponseEntity<FacilityView> facility(@PathVariable UUID id) {
    requireTenant(FACILITY);
    var result = organisation.facility(id).orElseThrow(OrganisationController::missing);
    return ResponseEntity.ok().eTag(tag(result.version())).body(FacilityView.of(result));
  }

  @PostMapping("/facilities")
  @ResponseStatus(HttpStatus.CREATED)
  public FacilityView create(
      @RequestBody FacilityInput input,
      @RequestHeader("Idempotency-Key") String requestKey,
      @RequestHeader(value = "traceparent", required = false) String trace) {
    requireTenant(FACILITY);
    return FacilityView.of(organisation.create(input, requestKey, trace));
  }

  @PutMapping("/facilities/{id}")
  public ResponseEntity<FacilityView> update(
      @PathVariable UUID id,
      @RequestBody FacilityInput input,
      @RequestHeader("If-Match") String match,
      @RequestHeader(value = "traceparent", required = false) String trace) {
    requireTenant(FACILITY);
    var result =
        organisation
            .update(id, input, version(match), trace)
            .orElseThrow(OrganisationController::missing);
    return ResponseEntity.ok().eTag(tag(result.version())).body(FacilityView.of(result));
  }

  @PutMapping("/facilities/{id}/deactivation")
  public FacilityView deactivate(
      @PathVariable UUID id,
      @RequestBody Deactivation input,
      @RequestHeader(value = "traceparent", required = false) String trace) {
    requireTenant(FACILITY);
    return FacilityView.of(
        organisation
            .deactivate(id, input.effectiveDate(), trace)
            .orElseThrow(OrganisationController::missing));
  }

  public record Deactivation(LocalDate effectiveDate) {}

  @ExceptionHandler({DuplicateKeyException.class, Organisation.Conflict.class})
  ProblemDetail conflict(RuntimeException failure) {
    String detail =
        failure instanceof Organisation.Conflict
            ? failure.getMessage()
            : "Facility code already exists in this tenant";
    return problem(HttpStatus.CONFLICT, "FACILITY-CONFLICT", detail).getBody();
  }

  private static void requireTenant(String permission) {
    if (RequestDataScope.require().permissions().get(permission) != RequestDataScope.Scope.TENANT) {
      throw new AccessDeniedException("Tenant-wide organisation permission is required");
    }
  }

  @ExceptionHandler(OrganisationAdministration.Invalid.class)
  ProblemDetail invalid(OrganisationAdministration.Invalid failure) {
    return problem(HttpStatus.BAD_REQUEST, failure.code(), failure.getMessage()).getBody();
  }

  private static long version(String match) {
    if (match.matches("\"[0-9]{1,19}\"")) {
      try {
        return Long.parseLong(match.substring(1, match.length() - 1));
      } catch (NumberFormatException ignored) {
        // Values outside the version range are invalid.
      }
    }
    throw problem(HttpStatus.BAD_REQUEST, "INVALID-VERSION", "A quoted record version is required");
  }

  private static String tag(long version) {
    return "\"" + version + "\"";
  }

  private static ErrorResponseException missing() {
    return problem(HttpStatus.NOT_FOUND, "NOT-FOUND", "Organisation record not found");
  }

  private static ErrorResponseException problem(HttpStatus status, String suffix, String detail) {
    var body = ProblemDetail.forStatusAndDetail(status, detail);
    body.setProperty("code", "TEN-" + suffix);
    return new ErrorResponseException(status, body, null);
  }

  public record ProfileView(String code, @JsonUnwrapped ProfileInput fields, long version) {
    static ProfileView of(Profile profile) {
      return new ProfileView(profile.code(), profile.fields(), profile.version());
    }
  }

  public record FacilityView(
      UUID id,
      @JsonUnwrapped FacilityInput fields,
      String status,
      LocalDate inactiveFrom,
      long version) {
    static FacilityView of(Facility facility) {
      return new FacilityView(
          facility.id(),
          facility.fields(),
          facility.status(),
          facility.inactiveFrom(),
          facility.version());
    }
  }

  public record FacilityPage(List<FacilityView> items, String nextCursor) {
    public FacilityPage {
      items = List.copyOf(items);
    }
  }
}
