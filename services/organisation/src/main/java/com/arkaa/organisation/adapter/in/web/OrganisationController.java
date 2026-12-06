package com.arkaa.organisation.adapter.in.web;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.organisation.application.Organisation;
import com.arkaa.organisation.application.Organisation.Facility;
import com.arkaa.organisation.application.Organisation.FacilityInput;
import com.arkaa.organisation.application.Organisation.Profile;
import com.arkaa.organisation.application.Organisation.ProfileInput;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.security.RequestDataScope;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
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
@Transactional(readOnly = true)
public class OrganisationController {
  private static final String PROFILE = "TEN.PROFILE.EDIT";
  private static final String FACILITY = "TEN.FACILITY.MANAGE";
  private static final int LIMIT = 200;
  private static final Set<String> TYPES =
      Set.of("HOSPITAL", "CLINIC", "DAY_CARE", "LAB", "PHARMACY", "DIAGNOSTIC");
  private final Organisation organisation;
  private final EventPublisher events;
  private final UuidV7 ids = new UuidV7();

  OrganisationController(Organisation organisation, EventPublisher events) {
    this.organisation = organisation;
    this.events = events;
  }

  @GetMapping("/profile")
  public ResponseEntity<Profile> profile() {
    requireTenant(PROFILE);
    var profile = organisation.profile().orElseThrow(OrganisationController::missing);
    return ResponseEntity.ok().eTag(tag(profile.version())).body(profile);
  }

  @PutMapping("/profile")
  @Transactional
  public ResponseEntity<Profile> updateProfile(
      @RequestBody ProfileInput input, @RequestHeader("If-Match") String match) {
    requireTenant(PROFILE);
    if (!valid(input.legalName(), 200)
        || !valid(input.displayName(), 120)
        || input.primaryContact() == null
        || !input.primaryContact().isObject()) {
      throw problem(HttpStatus.BAD_REQUEST, "INVALID-PROFILE", "Profile fields are invalid");
    }
    var profile =
        organisation
            .updateProfile(input, version(match))
            .orElseThrow(() ->
                organisation.profile().isPresent()
                    ? problem(HttpStatus.CONFLICT, "PROFILE-CONFLICT", "Profile version changed")
                    : missing());
    return ResponseEntity.ok().eTag(tag(profile.version())).body(profile);
  }

  @GetMapping("/facilities")
  public FacilityPage search(
      @RequestParam(defaultValue = "") String search,
      @RequestParam(defaultValue = "") String cursor) {
    requireTenant(FACILITY);
    if (search.length() > 200 || !cursor.matches("[A-Z0-9_-]{0,20}")) {
      throw problem(HttpStatus.BAD_REQUEST, "INVALID-SEARCH", "Search or cursor is invalid");
    }
    var rows = organisation.search(search, cursor);
    boolean more = rows.size() > LIMIT;
    return new FacilityPage(
        rows.subList(0, Math.min(rows.size(), LIMIT)),
        more ? rows.get(LIMIT - 1).fields().code() : null);
  }

  @GetMapping("/facilities/{id}")
  public ResponseEntity<Facility> facility(@PathVariable UUID id) {
    requireTenant(FACILITY);
    var result = organisation.facility(id).orElseThrow(OrganisationController::missing);
    return ResponseEntity.ok().eTag(tag(result.version())).body(result);
  }

  @PostMapping("/facilities")
  @Transactional
  @ResponseStatus(HttpStatus.CREATED)
  public Facility create(
      @RequestBody FacilityInput input,
      @RequestHeader("Idempotency-Key") String requestKey,
      @RequestHeader(value = "traceparent", required = false) String trace) {
    requireTenant(FACILITY);
    validate(input);
    if (!valid(requestKey, 128)) {
      throw problem(HttpStatus.BAD_REQUEST, "INVALID-REQUEST-KEY", "Request key is invalid");
    }
    var id = ids.generate();
    var result = organisation.create(id, input, requestKey);
    if (result.id().equals(id)) publish(id, "organisation.facility.created.v1", trace);
    return result;
  }

  @PutMapping("/facilities/{id}")
  @Transactional
  public ResponseEntity<Facility> update(
      @PathVariable UUID id,
      @RequestBody FacilityInput input,
      @RequestHeader("If-Match") String match,
      @RequestHeader(value = "traceparent", required = false) String trace) {
    requireTenant(FACILITY);
    validate(input);
    var result =
        organisation.update(id, input, version(match)).orElseThrow(OrganisationController::missing);
    publish(id, "organisation.facility.updated.v1", trace);
    return ResponseEntity.ok().eTag(tag(result.version())).body(result);
  }

  @PutMapping("/facilities/{id}/deactivation")
  @Transactional
  public Facility deactivate(
      @PathVariable UUID id,
      @RequestBody Deactivation input,
      @RequestHeader(value = "traceparent", required = false) String trace) {
    requireTenant(FACILITY);
    if (input.effectiveDate() == null) {
      throw problem(HttpStatus.BAD_REQUEST, "INVALID-DATE", "An effective date is required");
    }
    var result =
        organisation
            .deactivate(id, input.effectiveDate())
            .orElseThrow(OrganisationController::missing);
    if (result.changed()) publish(id, "organisation.facility.deactivated.v1", trace);
    return result.facility();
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

  private void publish(UUID id, String type, String trace) {
    var scope = RequestDataScope.require();
    String traceId =
        trace != null && trace.matches("00-(?!0{32}-)[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}")
            ? trace.substring(3, 35)
            : ids.generate().toString().replace("-", "");
    events.publish(
        new EventEnvelope(
            ids.generate(),
            URI.create("/organisation"),
            type,
            Instant.now(),
            scope.tenant().tenantId(),
            id,
            scope.actorId(),
            traceId,
            id.toString(),
            Map.of("facilityId", id)));
  }

  private static void validate(FacilityInput input) {
    if (input.code() == null
        || !input.code().matches("[A-Z0-9_-]{1,20}")
        || !valid(input.name(), 200)
        || input.type() == null
        || !TYPES.contains(input.type())
        || input.address() == null
        || !input.address().isObject()
        || !valid(input.stateCode(), 5)
        || !valid(input.timezone(), 40)
        || !ZoneId.getAvailableZoneIds().contains(input.timezone())
        || (input.gstin() != null && !input.gstin().matches("[0-9A-Z]{15}"))) {
      throw problem(HttpStatus.BAD_REQUEST, "INVALID-FACILITY", "Facility fields are invalid");
    }
  }

  private static int version(String match) {
    if (match.matches("\"[0-9]{1,10}\"")) {
      try {
        return Integer.parseInt(match.substring(1, match.length() - 1));
      } catch (NumberFormatException ignored) {
        // Values outside the version range are invalid.
      }
    }
    throw problem(HttpStatus.BAD_REQUEST, "INVALID-VERSION", "A quoted record version is required");
  }

  private static String tag(int version) {
    return "\"" + version + "\"";
  }

  private static boolean valid(String text, int maxLength) {
    return text != null && !text.isBlank() && text.length() <= maxLength;
  }

  private static ErrorResponseException missing() {
    return problem(HttpStatus.NOT_FOUND, "NOT-FOUND", "Organisation record not found");
  }

  private static ErrorResponseException problem(HttpStatus status, String suffix, String detail) {
    var body = ProblemDetail.forStatusAndDetail(status, detail);
    body.setProperty("code", "TEN-" + suffix);
    return new ErrorResponseException(status, body, null);
  }

  public record FacilityPage(List<Facility> items, String nextCursor) {
    public FacilityPage {
      items = List.copyOf(items);
    }
  }
}
