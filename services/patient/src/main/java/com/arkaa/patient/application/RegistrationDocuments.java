package com.arkaa.patient.application;

import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.domain.PrintedDocumentPolicy;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Issue;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Reason;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * PAT-101: issues a registration card or slip for a patient visible at the selected facility. The
 * document is rendered first; only a rendered document is recorded and audited, so a failed render
 * leaves the registration unchanged and the user prints later from the details. Only an active
 * patient is printed for, and the reprint number is taken under a per-patient, per-type lock so a
 * rendered document is never refused by a concurrent issue when it is recorded.
 */
public class RegistrationDocuments {
  static final Set<String> TYPES = Set.of("PATIENT_CARD", "PATIENT_REG_SLIP");

  /** Printed documents of the patient service. */
  public interface Store {
    /** True only for a patient of the caller's tenant that the caller may see. */
    boolean visible(Context c, UUID patient);

    /** True only for a visible patient whose status is ACTIVE. */
    boolean active(Context c, UUID patient);

    /**
     * Serialises issues of one document type for one patient until the transaction ends, so the
     * reprint number read next cannot be taken by a concurrent issue after rendering.
     */
    void lock(Context c, UUID patient, String type);

    OptionalInt lastReprint(Context c, UUID patient, String type);

    void record(Context c, UUID patient, String type, UUID document, Issue issue);

    /** Durable audit entry with user, time and reason; never patient identifiers in clear. */
    void audit(Context c, UUID patient, String type, Issue issue);
  }

  /** Document service (CORE-014): renders the PDF and returns a short-lived download link. */
  public interface Renderer {
    Rendered render(Context c, UUID patient, String type, int reprintNo);
  }

  public record Rendered(UUID documentId, String downloadUrl) {}

  public record Issued(UUID documentId, String downloadUrl, int reprintNo) {}

  /** Answered as 404 PATIENT_NOT_FOUND, also for another tenant's or a hidden patient. */
  public static final class PatientNotFound extends RuntimeException {
    public PatientNotFound() {
      super("PATIENT_NOT_FOUND");
    }
  }

  /** Answered as 409 PATIENT_NOT_ACTIVE: the record is inactive; nothing is printed. */
  public static final class PatientNotActive extends RuntimeException {
    public PatientNotActive() {
      super("PATIENT_NOT_ACTIVE");
    }
  }

  /** Answered as 503 DOCUMENT_SERVICE_UNAVAILABLE. */
  public static final class DocumentServiceUnavailable extends RuntimeException {
    public DocumentServiceUnavailable() {
      super("DOCUMENT_SERVICE_UNAVAILABLE");
    }
  }

  private final Store store;
  private final Renderer renderer;
  private final TransactionOperations transactions;

  /**
   * The lock, the reprint number, the render and the record run in one transaction, so the
   * transaction-scoped reprint lock is held until the document is recorded.
   */
  public RegistrationDocuments(Store store, Renderer renderer, TransactionOperations transactions) {
    this.store = store;
    this.renderer = renderer;
    this.transactions = transactions;
  }

  private static Context context(RequestDataScope user, UUID key, String permission) {
    Scope scope = user.permissions().get(permission);
    if (scope != Scope.FACILITY && scope != Scope.TENANT) {
      throw new AccessDeniedException("Facility access required");
    }
    return new Context(user.tenant().tenantId(), user.facility().facilityId(), user.actorId(), key);
  }

  public Issued issue(
      RequestDataScope user,
      UUID key,
      UUID patient,
      String type,
      Reason reason,
      String reasonText) {
    var c = context(user, key, "PAT.CARD.PRINT");
    if (!TYPES.contains(type)) {
      throw new IllegalArgumentException("Unknown document type");
    }
    if (patient == null || !store.visible(c, patient)) {
      throw new PatientNotFound();
    }
    if (!store.active(c, patient)) {
      throw new PatientNotActive();
    }
    return transactions.execute(
        status -> {
          store.lock(c, patient, type);
          var issue =
              PrintedDocumentPolicy.next(store.lastReprint(c, patient, type), reason, reasonText);
          var rendered = renderer.render(c, patient, type, issue.reprintNo());
          store.record(c, patient, type, rendered.documentId(), issue);
          store.audit(c, patient, type, issue);
          return new Issued(rendered.documentId(), rendered.downloadUrl(), issue.reprintNo());
        });
  }
}
