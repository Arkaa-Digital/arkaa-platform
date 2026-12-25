package com.arkaa.patient.adapter.in.web;

import com.arkaa.patient.adapter.out.document.DocumentServiceClient.TemplateMissing;
import com.arkaa.patient.application.RegistrationDocuments;
import com.arkaa.patient.application.RegistrationDocuments.AlreadyIssued;
import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import com.arkaa.patient.application.RegistrationDocuments.Issued;
import com.arkaa.patient.application.RegistrationDocuments.PatientNotActive;
import com.arkaa.patient.application.RegistrationDocuments.PatientNotFound;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Reason;
import com.arkaa.patient.domain.PrintedDocumentPolicy.RefusedException;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequiresPermission;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** PAT-101: registration card and slip of a patient, and the documents printed so far. */
@RestController
@RequestMapping("/api/v1/patients/{id}/documents")
public class PatientDocumentController {
  private final RegistrationDocuments documents;

  public PatientDocumentController(RegistrationDocuments documents) {
    this.documents = documents;
  }

  /** The request of the contract's PatientDocumentRequest. */
  public record Request(String documentType, Reason reasonCode, String reasonText) {}

  /** One entry of the contract's PatientDocument; the record's own key is not exposed. */
  public record Document(
      UUID documentId,
      String documentType,
      int reprintNo,
      String reasonCode,
      Instant issuedAt,
      UUID issuedBy) {}

  public record Page(List<Document> items, String nextCursor) {
    public Page {
      items = List.copyOf(items);
    }
  }

  @PostMapping
  @RequiresPermission("PAT.CARD.PRINT")
  public ResponseEntity<Issued> issue(
      @PathVariable UUID id,
      @RequestHeader("Idempotency-Key") UUID key,
      @RequestBody Request input) {
    if (input == null) {
      throw new IllegalArgumentException("A document type is required");
    }
    var issued =
        documents.issue(
            RequestDataScope.require(),
            key,
            id,
            input.documentType(),
            input.reasonCode(),
            input.reasonText());
    return ResponseEntity.status(HttpStatus.CREATED)
        .cacheControl(CacheControl.noStore())
        .body(issued);
  }

  @GetMapping
  @RequiresPermission("PAT.PATIENT.READ")
  public Page printed(
      @PathVariable UUID id,
      @RequestParam(required = false) String cursor,
      @RequestHeader(value = "X-Request-Id", required = false) UUID request) {
    var page =
        documents.printed(
            RequestDataScope.require(), request == null ? UUID.randomUUID() : request, id, cursor);
    return new Page(
        page.items().stream().map(PatientDocumentController::document).toList(), page.nextCursor());
  }

  static Document document(RegistrationDocuments.Printed printed) {
    return new Document(
        printed.documentId(),
        printed.documentType(),
        printed.reprintNo(),
        printed.reasonCode(),
        printed.issuedAt(),
        printed.issuedBy());
  }

  @ExceptionHandler(PatientNotFound.class)
  ProblemDetail notFound() {
    return problem(HttpStatus.NOT_FOUND, "PATIENT_NOT_FOUND", null);
  }

  @ExceptionHandler(PatientNotActive.class)
  ProblemDetail notActive() {
    return problem(HttpStatus.CONFLICT, "PATIENT_NOT_ACTIVE", "Only an active patient is printed");
  }

  @ExceptionHandler(AlreadyIssued.class)
  ProblemDetail alreadyIssued(AlreadyIssued replay) {
    var problem = problem(HttpStatus.CONFLICT, "DOCUMENT_ALREADY_ISSUED", null);
    problem.setProperty("documentId", replay.documentId());
    problem.setProperty("reprintNo", replay.reprintNo());
    return problem;
  }

  @ExceptionHandler(DuplicateKeyException.class)
  ProblemDetail concurrentReplay() {
    return problem(HttpStatus.CONFLICT, "DOCUMENT_ALREADY_ISSUED", null);
  }

  @ExceptionHandler(RefusedException.class)
  ProblemDetail refused(RefusedException refused) {
    return problem(HttpStatus.UNPROCESSABLE_CONTENT, refused.refusal().name(), null);
  }

  @ExceptionHandler(TemplateMissing.class)
  ProblemDetail templateMissing() {
    return problem(
        HttpStatus.UNPROCESSABLE_CONTENT,
        "DOCUMENT_TEMPLATE_MISSING",
        "This facility has no template for this document yet; ask an administrator.");
  }

  @ExceptionHandler(DocumentServiceUnavailable.class)
  ProblemDetail unavailable() {
    return problem(
        HttpStatus.SERVICE_UNAVAILABLE,
        "DOCUMENT_SERVICE_UNAVAILABLE",
        "The patient is registered. Printing is not available now; print later from the details.");
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail rejected() {
    return problem(HttpStatus.BAD_REQUEST, "PAT-REQUEST-REJECTED", null);
  }

  private static ProblemDetail problem(HttpStatus status, String code, String detail) {
    var problem = ProblemDetail.forStatus(status);
    problem.setProperty("code", code);
    if (detail != null) {
      problem.setDetail(detail);
    }
    return problem;
  }
}
