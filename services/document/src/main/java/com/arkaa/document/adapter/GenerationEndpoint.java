package com.arkaa.document.adapter;

import com.arkaa.document.application.DocumentGeneration;
import com.arkaa.document.application.DocumentGeneration.InvalidRequest;
import com.arkaa.document.application.DocumentGeneration.Request;
import com.arkaa.document.application.DocumentService.IdempotencyKeyReused;
import com.arkaa.document.application.DocumentService.TemplateNotFound;
import com.arkaa.platform.security.RequestDataScope;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** POST /api/document/v1/documents (PAT-101); the download link is never cached. */
@RestController
public record GenerationEndpoint(DocumentGeneration generation) {
  public record Created(UUID documentId, URI downloadUrl) {}

  @PostMapping("/api/document/v1/documents")
  public ResponseEntity<Created> generate(
      @RequestHeader("Idempotency-Key") UUID key, @RequestBody Request request) {
    var generated = generation.generate(RequestDataScope.require(), key, request);
    return ResponseEntity.status(HttpStatus.CREATED)
        .cacheControl(CacheControl.noStore())
        .body(new Created(generated.id(), generated.downloadUrl()));
  }

  @ExceptionHandler(InvalidRequest.class)
  ProblemDetail invalid(InvalidRequest refused) {
    var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, refused.getMessage());
    problem.setProperty("code", "DOCUMENT_REQUEST_INVALID");
    return problem;
  }

  @ExceptionHandler(IdempotencyKeyReused.class)
  ProblemDetail reused(IdempotencyKeyReused refused) {
    var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, refused.getMessage());
    problem.setProperty("code", "DOCUMENT_IDEMPOTENCY_KEY_REUSED");
    return problem;
  }

  @ExceptionHandler(TemplateNotFound.class)
  ProblemDetail missing() {
    var problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.UNPROCESSABLE_CONTENT, "No active template for the facility or tenant");
    problem.setProperty("code", "DOCUMENT_TEMPLATE_MISSING");
    return problem;
  }
}
