package com.arkaa.encounter.adapter.in.web;

import com.arkaa.encounter.application.EncounterRepository.CareEpisode;
import com.arkaa.encounter.application.EncounterRepository.Encounter;
import com.arkaa.encounter.application.Encounters;
import com.arkaa.encounter.domain.CareEpisodeInput;
import com.arkaa.encounter.domain.EncounterInput;
import com.arkaa.encounter.domain.EncounterStatus;
import com.arkaa.platform.security.RequestDataScope;
import java.net.URI;
import java.time.Instant;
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
import org.springframework.web.bind.annotation.RestController;

/** Encounter and care episode API (contracts/openapi.yaml); facility-scoped access only. */
@RestController
public class EncounterController {
  static final String VIEW = "ENC.ENCOUNTER.VIEW";
  static final String MANAGE = "ENC.ENCOUNTER.MANAGE";
  private final Encounters encounters;

  EncounterController(Encounters encounters) {
    this.encounters = encounters;
  }

  @GetMapping("/api/v1/encounters/{id}")
  ResponseEntity<EncounterView> find(
      @PathVariable UUID id, @RequestHeader(value = "traceparent", required = false) String trace) {
    var scope = require(VIEW);
    return encounters
        .read(scope.tenant().tenantId(), scope.facility().facilityId(), id, trace)
        .map(e -> ok(HttpStatus.OK, e.version(), EncounterView.from(e)))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @PostMapping("/api/v1/encounters")
  ResponseEntity<EncounterView> start(
      @RequestHeader("Idempotency-Key") UUID request,
      @RequestHeader(value = "traceparent", required = false) String trace,
      @RequestBody EncounterInput input) {
    var scope = require(MANAGE);
    var e =
        encounters.start(
            scope.tenant().tenantId(),
            scope.facility().facilityId(),
            scope.actorId(),
            request,
            input,
            trace);
    return ResponseEntity.created(URI.create("/api/v1/encounters/" + e.id()))
        .cacheControl(CacheControl.noStore())
        .eTag(tag(e.version()))
        .body(EncounterView.from(e));
  }

  record Finish(EncounterStatus status) {}

  @PostMapping("/api/v1/encounters/{id}/finish")
  ResponseEntity<EncounterView> finish(
      @PathVariable UUID id,
      @RequestHeader("If-Match") String match,
      @RequestHeader(value = "traceparent", required = false) String trace,
      @RequestBody Finish body) {
    var scope = require(MANAGE);
    if (body == null || body.status() == null || !body.status().finished()) {
      throw new Encounters.Refused("ENC-STATUS-INVALID", "Finish as COMPLETED or CANCELLED");
    }
    return encounters
        .finish(
            scope.tenant().tenantId(),
            scope.facility().facilityId(),
            scope.actorId(),
            id,
            version(match),
            body.status(),
            trace)
        .map(e -> ok(HttpStatus.OK, e.version(), EncounterView.from(e)))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @GetMapping("/api/v1/care-episodes/{id}")
  ResponseEntity<EpisodeView> episode(
      @PathVariable UUID id, @RequestHeader(value = "traceparent", required = false) String trace) {
    var scope = require(VIEW);
    return encounters
        .readEpisode(scope.tenant().tenantId(), scope.facility().facilityId(), id, trace)
        .map(e -> ok(HttpStatus.OK, e.version(), EpisodeView.from(e)))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @PostMapping("/api/v1/care-episodes")
  ResponseEntity<EpisodeView> open(
      @RequestHeader("Idempotency-Key") UUID request,
      @RequestHeader(value = "traceparent", required = false) String trace,
      @RequestBody CareEpisodeInput input) {
    var scope = require(MANAGE);
    var e =
        encounters.openEpisode(
            scope.tenant().tenantId(),
            scope.facility().facilityId(),
            scope.actorId(),
            request,
            input,
            trace);
    return ResponseEntity.created(URI.create("/api/v1/care-episodes/" + e.id()))
        .cacheControl(CacheControl.noStore())
        .eTag(tag(e.version()))
        .body(EpisodeView.from(e));
  }

  @PostMapping("/api/v1/care-episodes/{id}/close")
  ResponseEntity<EpisodeView> close(
      @PathVariable UUID id,
      @RequestHeader("If-Match") String match,
      @RequestHeader(value = "traceparent", required = false) String trace) {
    var scope = require(MANAGE);
    return encounters
        .closeEpisode(
            scope.tenant().tenantId(),
            scope.facility().facilityId(),
            scope.actorId(),
            id,
            version(match),
            trace)
        .map(e -> ok(HttpStatus.OK, e.version(), EpisodeView.from(e)))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  @ExceptionHandler(Encounters.Refused.class)
  ProblemDetail refused(Encounters.Refused refused) {
    var problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, refused.getMessage());
    problem.setProperty("code", refused.code());
    return problem;
  }

  @ExceptionHandler({Encounters.Conflict.class, DuplicateKeyException.class})
  ProblemDetail conflict() {
    var problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.CONFLICT,
            "The encounter conflicts with its current state or with an open admission");
    problem.setProperty("code", "ENC-CONFLICT");
    return problem;
  }

  /** Facility or tenant scope only: encounters are facility records. */
  private static RequestDataScope require(String permission) {
    var scope = RequestDataScope.require();
    var granted = scope.permissions().get(permission);
    if (granted != RequestDataScope.Scope.FACILITY && granted != RequestDataScope.Scope.TENANT) {
      throw new AccessDeniedException("Encounter permission required");
    }
    return scope;
  }

  static long version(String match) {
    if (match == null || !match.matches("\"[0-9]{1,18}\"")) {
      throw new Encounters.Refused("ENC-VERSION-INVALID", "Send the version from the ETag");
    }
    return Long.parseLong(match.substring(1, match.length() - 1));
  }

  private static String tag(long version) {
    return "\"" + version + "\"";
  }

  private static <T> ResponseEntity<T> ok(HttpStatus status, long version, T body) {
    return ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore())
        .eTag(tag(version))
        .body(body);
  }

  record EncounterView(
      UUID id,
      UUID patientId,
      EncounterInput.Type encounterType,
      UUID departmentId,
      UUID attendingPractitionerId,
      EncounterInput.PayerClass payerClass,
      UUID parentEncounterId,
      UUID careEpisodeId,
      EncounterStatus status,
      Instant startedAt,
      Instant finishedAt,
      long version) {
    static EncounterView from(Encounter e) {
      var d = e.details();
      return new EncounterView(
          e.id(),
          d.patientId(),
          d.encounterType(),
          d.departmentId(),
          d.attendingPractitionerId(),
          d.payerClass(),
          d.parentEncounterId(),
          d.careEpisodeId(),
          e.status(),
          e.startedAt(),
          e.finishedAt(),
          e.version());
    }
  }

  record EpisodeView(
      UUID id,
      UUID patientId,
      CareEpisodeInput.EpisodeType episodeType,
      String status,
      Instant openedAt,
      Instant closedAt,
      long version) {
    static EpisodeView from(CareEpisode e) {
      return new EpisodeView(
          e.id(),
          e.details().patientId(),
          e.details().episodeType(),
          e.status(),
          e.openedAt(),
          e.closedAt(),
          e.version());
    }
  }
}
