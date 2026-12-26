package com.arkaa.patient.adapter.in.web;

import com.arkaa.patient.application.Directory;
import com.arkaa.patient.application.ImportRow;
import com.arkaa.patient.application.PatientOperations;
import com.arkaa.patient.application.PatientRegistration;
import com.arkaa.patient.application.Registration;
import com.arkaa.patient.application.Registrations.Details;
import com.arkaa.patient.application.Registrations.Registered;
import com.arkaa.platform.export.ExportIdCheck;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequiresPermission;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/patients")
public class PatientController {
  private final PatientOperations operations;
  private final PatientRegistration registration;

  public PatientController(PatientOperations operations, PatientRegistration registration) {
    this.operations = operations;
    this.registration = registration;
  }

  @PostMapping
  @RequiresPermission("PAT.PATIENT.CREATE")
  public ResponseEntity<Registered> register(
      @RequestHeader("Idempotency-Key") UUID key, @RequestBody Registration input) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(registration.register(RequestDataScope.require(), key, input));
  }

  @GetMapping("/{id}")
  @RequiresPermission("PAT.PATIENT.READ")
  public Details details(
      @PathVariable UUID id,
      @RequestHeader(value = "X-Request-Id", required = false) UUID request) {
    return registration.details(
        RequestDataScope.require(), request == null ? UUID.randomUUID() : request, id);
  }

  @PostMapping("/search")
  @RequiresPermission("PAT.PATIENT.READ")
  public Directory.Page search(
      @RequestHeader("Idempotency-Key") UUID key,
      @RequestHeader(value = ExportIdCheck.HEADER, required = false) String exportId,
      @RequestBody Directory.Filter input) {
    return operations.page(
        RequestDataScope.require(), key, input, false, ExportIdCheck.header(exportId).orElse(null));
  }

  @PostMapping("/duplicates")
  @RequiresPermission("PAT.PATIENT.READ")
  public List<Directory.Result> duplicates(
      @RequestHeader("Idempotency-Key") UUID key, @RequestBody Directory.Duplicate input) {
    return operations.duplicates(RequestDataScope.require(), key, input);
  }

  @PostMapping(value = "/export", produces = "text/csv")
  @RequiresPermission("PAT.PATIENT.EXPORT")
  public ResponseEntity<String> export(
      @RequestHeader("Idempotency-Key") UUID key, @RequestBody Directory.Filter input) {
    var page = operations.page(RequestDataScope.require(), key, input, true);
    var csv = new StringBuilder("Name,Age,Gender,Blood group,Status,Registered,Emergency\r\n");
    page.items().forEach(row -> csv.append(row.csv()));
    var response =
        ResponseEntity.ok().header("Content-Disposition", "attachment; filename=patients.csv");
    if (page.nextCursor() != null) response.header("X-Next-Cursor", page.nextCursor());
    return response.body(csv.toString());
  }

  @PostMapping("/imports")
  @RequiresPermission("PAT.PATIENT.IMPORT")
  public void ingest(@RequestHeader("Idempotency-Key") UUID key, @RequestBody ImportRow input) {
    operations.ingest(RequestDataScope.require(), key, input);
  }

  @ExceptionHandler(PatientRegistration.NotFound.class)
  ProblemDetail notFound() {
    var problem = ProblemDetail.forStatus(HttpStatus.NOT_FOUND);
    problem.setProperty("code", "PATIENT_NOT_FOUND");
    return problem;
  }

  @ExceptionHandler(PatientRegistration.DuplicateRefused.class)
  ProblemDetail duplicate() {
    var problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
    problem.setProperty("code", "PATIENT_DUPLICATE");
    return problem;
  }

  @ExceptionHandler(PatientRegistration.SeriesMissing.class)
  ProblemDetail seriesMissing() {
    var problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_CONTENT);
    problem.setProperty("code", "UHID_SERIES_MISSING");
    problem.setDetail("This facility has no UHID series yet; ask an administrator to set one up.");
    return problem;
  }

  @ExceptionHandler({IllegalArgumentException.class, DuplicateKeyException.class})
  ProblemDetail failure(RuntimeException failure) {
    var problem =
        ProblemDetail.forStatus(
            failure instanceof DuplicateKeyException
                ? HttpStatus.CONFLICT
                : HttpStatus.BAD_REQUEST);
    problem.setProperty("code", "PAT-REQUEST-REJECTED");
    return problem;
  }
}
