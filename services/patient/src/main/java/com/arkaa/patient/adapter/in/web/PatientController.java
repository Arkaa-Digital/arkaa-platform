package com.arkaa.patient.adapter.in.web;

import com.arkaa.patient.application.Directory;
import com.arkaa.patient.application.ImportRow;
import com.arkaa.patient.application.PatientOperations;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequiresPermission;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/patients")
public class PatientController {
  private final PatientOperations operations;

  public PatientController(PatientOperations operations) {
    this.operations = operations;
  }

  @PostMapping("/search")
  @RequiresPermission("PAT.PATIENT.READ")
  public Directory.Page search(
      @RequestHeader("Idempotency-Key") UUID key, @RequestBody Directory.Filter input) {
    return operations.page(RequestDataScope.require(), key, input, false);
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
