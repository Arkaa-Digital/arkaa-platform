package com.arkaa.document.application;

import com.arkaa.document.application.DocumentService.Generated;
import com.arkaa.document.application.DocumentService.Snapshot;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.access.AccessDeniedException;

/**
 * PAT-101: service-to-service document generation (POST /api/document/v1/documents). The caller
 * needs DOC.DOCUMENT.GENERATE at facility or tenant scope; the document is rendered from the active
 * template of the caller's selected facility only, never of a facility named in the request. Fields
 * are printed as given, so callers send masked identifiers only; a field named for Aadhaar or ABHA
 * that still holds a full 12 or 14 digit number is refused, so the masking rule (AC-PAT1-01..03)
 * also holds at the printer.
 */
public class DocumentGeneration {
  public static final String PERMISSION = "DOC.DOCUMENT.GENERATE";
  private static final Pattern TEMPLATE = Pattern.compile("^[A-Z][A-Z0-9_]{1,63}$");
  private static final Pattern LANGUAGE = Pattern.compile("^[a-z]{2}(-[A-Z]{2})?$");
  private static final Pattern FIELD = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
  private static final Pattern NATIONAL_ID_FIELD = Pattern.compile("(?i).*(aadhaar|aadhar|abha).*");
  private static final Pattern FULL_NUMBER = Pattern.compile("\\d{12,}");

  public record Request(
      String templateCode,
      String language,
      String entityType,
      UUID entityId,
      UUID patientId,
      String documentNumber,
      String hospital,
      Map<String, String> fields) {
    public Request {
      fields = fields == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }
  }

  /** Answered as 400 with the reason; nothing is rendered or stored. */
  public static final class InvalidRequest extends RuntimeException {
    public InvalidRequest(String reason) {
      super(reason);
    }
  }

  private final DocumentService documents;

  public DocumentGeneration(DocumentService documents) {
    this.documents = documents;
  }

  public Generated generate(RequestDataScope user, UUID idempotencyKey, Request request) {
    Scope scope = user.permissions().get(PERMISSION);
    if (scope != Scope.FACILITY && scope != Scope.TENANT) {
      throw new AccessDeniedException("Document generation permission required");
    }
    if (idempotencyKey == null) {
      throw new InvalidRequest("Idempotency-Key is required");
    }
    validate(request);
    var snapshot =
        new Snapshot(
            request.entityType(),
            request.entityId(),
            request.patientId(),
            request.documentNumber(),
            request.hospital(),
            request.fields());
    return documents.generate(
        idempotencyKey,
        request.templateCode(),
        request.language(),
        user.facility().facilityId(),
        snapshot);
  }

  private static void validate(Request r) {
    if (r == null) {
      throw new InvalidRequest("A request body is required");
    }
    require(
        r.templateCode() != null && TEMPLATE.matcher(r.templateCode()).matches(), "templateCode");
    require(r.language() != null && LANGUAGE.matcher(r.language()).matches(), "language");
    require(text(r.entityType(), 40), "entityType");
    require(r.entityId() != null, "entityId");
    require(text(r.documentNumber(), 80), "documentNumber");
    require(text(r.hospital(), 200), "hospital");
    require(r.fields() != null && r.fields().size() <= 50, "fields");
    r.fields()
        .forEach((name, value) -> {
          require(name != null && FIELD.matcher(name).matches(), "fields");
          require(value != null && value.length() <= 500, "fields");
          require(masked(name, value), "fields");
        });
  }

  /** Aadhaar (12 digits) and ABHA numbers (14 digits) may only be printed masked. */
  static boolean masked(String name, String value) {
    if (!NATIONAL_ID_FIELD.matcher(name).matches()) {
      return true;
    }
    return !FULL_NUMBER.matcher(value.replaceAll("[\\s-]", "")).find();
  }

  private static boolean text(String value, int max) {
    return value != null && !value.isBlank() && value.length() <= max;
  }

  private static void require(boolean valid, String field) {
    if (!valid) {
      throw new InvalidRequest("Invalid " + field);
    }
  }
}
