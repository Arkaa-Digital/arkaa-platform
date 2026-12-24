package com.arkaa.patient.application;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.patient.application.Directory.Context;
import com.arkaa.patient.domain.PrintedDocumentPolicy;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Issue;
import com.arkaa.patient.domain.PrintedDocumentPolicy.Reason;
import com.arkaa.platform.events.EventEnvelope;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.net.URI;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
public final class RegistrationDocuments {
  static final Set<String> TYPES = Set.of("PATIENT_CARD", "PATIENT_REG_SLIP");
  static final int PAGE = 50;
  static final String ISSUED = "pat.patient.document-issued.v1";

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

    /** Printed documents of a visible patient, newest first, older than {@code before}. */
    List<Printed> printed(Context c, UUID patient, UUID before, int limit);

    /** The document this actor already issued with the request's Idempotency-Key, if any. */
    Optional<Printed> issuedWith(Context c);

    /** Durable audit entry for a read of the printed documents. */
    void auditRead(Context c, UUID patient);
  }

  /** Document service (CORE-014): renders the PDF and returns a short-lived download link. */
  public interface Renderer {
    Rendered render(Context c, UUID patient, String type, int reprintNo);
  }

  public record Rendered(UUID documentId, String downloadUrl) {}

  public record Issued(UUID documentId, String downloadUrl, int reprintNo) {}

  /** One printed document; {@code id} is the record's own key and only used for paging. */
  public record Printed(
      UUID id,
      UUID documentId,
      String documentType,
      int reprintNo,
      String reasonCode,
      Instant issuedAt,
      UUID issuedBy) {}

  /** One page of printed documents and the opaque cursor of the next page, if any. */
  public record Page(List<Printed> items, String nextCursor) {
    public Page {
      items = List.copyOf(items);
    }
  }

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

  /**
   * Answered as 409 DOCUMENT_ALREADY_ISSUED: the Idempotency-Key was already used by this user;
   * nothing is printed, recorded or announced again.
   */
  public static final class AlreadyIssued extends RuntimeException {
    private final UUID documentId;
    private final int reprintNo;

    public AlreadyIssued(UUID documentId, int reprintNo) {
      super("DOCUMENT_ALREADY_ISSUED");
      this.documentId = documentId;
      this.reprintNo = reprintNo;
    }

    public UUID documentId() {
      return documentId;
    }

    public int reprintNo() {
      return reprintNo;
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
  private final EventPublisher events;
  private final Clock clock;
  private final UuidV7 ids = new UuidV7();

  /**
   * The lock, the reprint number, the render, the record and the event run in one transaction, so
   * the transaction-scoped reprint lock is held until the document is recorded and announced.
   */
  public RegistrationDocuments(
      Store store,
      Renderer renderer,
      TransactionOperations transactions,
      EventPublisher events,
      Clock clock) {
    this.store = Objects.requireNonNull(store, "store");
    this.renderer = Objects.requireNonNull(renderer, "renderer");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.events = Objects.requireNonNull(events, "events");
    this.clock = Objects.requireNonNull(clock, "clock");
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
    // Visibility is read inside the transaction: the tenant is set only when one begins.
    return transactions.execute(status -> {
      if (patient == null || !store.visible(c, patient)) {
        throw new PatientNotFound();
      }
      if (!store.active(c, patient)) {
        throw new PatientNotActive();
      }
      store.lock(c, patient, type);
      var replay = store.issuedWith(c);
      if (replay.isPresent()) {
        throw new AlreadyIssued(replay.get().documentId(), replay.get().reprintNo());
      }
      var issue =
          PrintedDocumentPolicy.next(store.lastReprint(c, patient, type), reason, reasonText);
      var rendered = renderer.render(c, patient, type, issue.reprintNo());
      store.record(c, patient, type, rendered.documentId(), issue);
      store.audit(c, patient, type, issue);
      events.publish(issued(c, patient, type, issue.reprintNo()));
      return new Issued(rendered.documentId(), rendered.downloadUrl(), issue.reprintNo());
    });
  }

  /** Printed documents of a patient visible at the selected facility; every read is audited. */
  public Page printed(RequestDataScope user, UUID key, UUID patient, String cursor) {
    var c = context(user, key, "PAT.PATIENT.READ");
    UUID before = decode(cursor);
    return transactions.execute(status -> {
      if (patient == null || !store.visible(c, patient)) {
        throw new PatientNotFound();
      }
      var rows = store.printed(c, patient, before, PAGE + 1);
      var items = List.copyOf(rows.subList(0, Math.min(PAGE, rows.size())));
      store.auditRead(c, patient);
      String next = rows.size() > PAGE ? encode(items.getLast().id()) : null;
      return new Page(items, next);
    });
  }

  private EventEnvelope issued(Context c, UUID patient, String type, int reprintNo) {
    return new EventEnvelope(
        ids.generate(),
        URI.create("/patient"),
        ISSUED,
        clock.instant(),
        c.tenant(),
        c.facility(),
        c.actor(),
        ids.generate().toString().replace("-", ""),
        patient.toString(),
        Map.of("patientId", patient, "documentType", type, "reprintNo", reprintNo));
  }

  static String encode(UUID id) {
    var bytes =
        ByteBuffer.allocate(16)
            .putLong(id.getMostSignificantBits())
            .putLong(id.getLeastSignificantBits())
            .array();
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  static UUID decode(String cursor) {
    if (cursor == null || cursor.isEmpty()) {
      return null;
    }
    if (cursor.length() != 22) {
      throw new IllegalArgumentException("Invalid cursor");
    }
    var buffer = ByteBuffer.wrap(Base64.getUrlDecoder().decode(cursor));
    return new UUID(buffer.getLong(), buffer.getLong());
  }
}
