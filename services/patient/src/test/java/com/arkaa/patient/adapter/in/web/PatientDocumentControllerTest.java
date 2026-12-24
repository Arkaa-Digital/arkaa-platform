package com.arkaa.patient.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.patient.application.RegistrationDocuments.AlreadyIssued;
import com.arkaa.patient.application.RegistrationDocuments.Printed;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Refusal;
import com.arkaa.patient.domain.PrintedDocumentPolicy.RefusedException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;

class PatientDocumentControllerTest {
  private final PatientDocumentController controller = new PatientDocumentController(null);

  private static void assertProblem(ProblemDetail problem, int status, String code) {
    assertEquals(status, problem.getStatus());
    assertEquals(code, problem.getProperties().get("code"));
  }

  @Test
  void refusalsAreAnsweredWithTheirContractCodes() {
    assertProblem(controller.notFound(), 404, "PATIENT_NOT_FOUND");
    assertProblem(controller.notActive(), 409, "PATIENT_NOT_ACTIVE");
    assertProblem(
        controller.refused(new RefusedException(Refusal.REPRINT_REASON_REQUIRED)),
        422,
        "REPRINT_REASON_REQUIRED");
    assertProblem(controller.templateMissing(), 422, "DOCUMENT_TEMPLATE_MISSING");
    assertProblem(controller.rejected(), 400, "PAT-REQUEST-REJECTED");
    assertProblem(controller.concurrentReplay(), 409, "DOCUMENT_ALREADY_ISSUED");
  }

  @Test
  void aRepeatedRequestNamesTheDocumentAlreadyIssued() {
    var document = UUID.randomUUID();
    var problem = controller.alreadyIssued(new AlreadyIssued(document, 1));
    assertProblem(problem, 409, "DOCUMENT_ALREADY_ISSUED");
    assertEquals(document, problem.getProperties().get("documentId"));
    assertEquals(1, problem.getProperties().get("reprintNo"));
  }

  @Test
  void anUnavailableDocumentServiceTellsTheUserToPrintLaterFromTheDetails() {
    var problem = controller.unavailable();
    assertProblem(problem, 503, "DOCUMENT_SERVICE_UNAVAILABLE");
    assertTrue(problem.getDetail().contains("print later from the details"));
  }

  @Test
  void aListedDocumentCarriesTheContractFieldsOnlyAndNotTheRecordKey() {
    var printed =
        new Printed(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "PATIENT_CARD",
            1,
            "LOST",
            Instant.parse("2026-12-25T04:00:00Z"),
            UUID.randomUUID());
    var document = PatientDocumentController.document(printed);
    assertEquals(printed.documentId(), document.documentId());
    assertEquals("LOST", document.reasonCode());
    assertEquals(printed.issuedBy(), document.issuedBy());
    var names =
        Arrays.stream(PatientDocumentController.Document.class.getRecordComponents())
            .map(component -> component.getName())
            .toList();
    assertEquals(
        List.of("documentId", "documentType", "reprintNo", "reasonCode", "issuedAt", "issuedBy"),
        names);
  }
}
