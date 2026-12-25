package com.arkaa.document.application;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

public class DocumentService {
  public static final String VERIFY_PATH = "/api/document/v1/verifications/";
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

  public record Template(
      String code,
      String module,
      UUID facility,
      String language,
      String paper,
      String html,
      String css,
      int version) {}

  public record Published(
      UUID id, String code, int version, String html, String css, String paper) {}

  public record Snapshot(
      String entityType,
      UUID entityId,
      UUID patientId,
      String number,
      String hospital,
      Map<String, String> fields) {
    public Snapshot {
      fields = Map.copyOf(fields);
    }
  }

  public record StoredPdf(UUID id, URI downloadUrl) {}

  public record Generated(UUID id, String code, URI downloadUrl) {}

  /** A document already recorded for an Idempotency-Key in the caller's tenant. */
  public record Issued(UUID id, String code, String documentType, String hash) {}

  /** The Idempotency-Key was used before for a different document; nothing is rendered. */
  public static final class IdempotencyKeyReused extends RuntimeException {
    public IdempotencyKeyReused() {
      super("The Idempotency-Key was used for a different document");
    }
  }

  public static final class TemplateNotFound extends RuntimeException {
    public TemplateNotFound() {
      super("No published template matches the requested code, language and facility");
    }
  }

  public interface Repository {
    void publish(UUID id, Template template, PersistenceContext context);

    Published active(String code, String language, UUID facility, UUID tenant);

    /** The document recorded for this key in the tenant, read under the tenant's row security. */
    Optional<Issued> issued(UUID tenant, UUID idempotencyKey);

    void record(
        UUID id,
        UUID idempotencyKey,
        UUID facility,
        Published template,
        Snapshot snapshot,
        UUID file,
        String code,
        String hash,
        PersistenceContext context);
  }

  public interface Renderer {
    byte[] render(Published template, Map<String, String> fields, URI verification);
  }

  public interface PdfStorage {
    StoredPdf store(UUID documentId, byte[] pdf);

    /** A fresh signed download link for a document stored before. */
    URI link(UUID documentId);
  }

  private final Repository repository;
  private final Renderer renderer;
  private final PdfStorage storage;
  private final URI origin;
  private final UuidV7 ids;
  private final TransactionOperations transactions;

  public DocumentService(
      Repository repository,
      Renderer renderer,
      PdfStorage storage,
      URI origin,
      Clock clock,
      TransactionOperations transactions) {
    this.repository = repository;
    this.renderer = renderer;
    this.storage = storage;
    this.origin = origin;
    this.ids = new UuidV7(clock);
    this.transactions = transactions;
  }

  @Transactional
  public void publish(Template template) {
    repository.publish(ids.generate(), template, PersistenceContext.require());
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  /**
   * Renders and records one document per (tenant, Idempotency-Key) (standard 02 §8): a repeated key
   * answers the same document with a fresh download link and never renders again; a repeated key
   * for a different document is refused. Of two concurrent first requests only one is recorded.
   */
  public Generated generate(
      UUID idempotencyKey, String templateCode, String language, UUID facility, Snapshot snapshot) {
    Objects.requireNonNull(idempotencyKey);
    var context = PersistenceContext.require();
    var tenant = context.tenant().tenantId();
    var hash = hash(snapshot);
    var before = transactions.execute(transaction -> repository.issued(tenant, idempotencyKey));
    if (before != null && before.isPresent()) {
      return replay(before.get(), templateCode, hash);
    }
    var template =
        Objects.requireNonNull(
            transactions.execute(transaction ->
                repository.active(templateCode, language, facility, context.tenant().tenantId())));
    var id = ids.generate();
    var token = new byte[15];
    RANDOM.nextBytes(token);
    var code = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    var pdf = renderer.render(template, printed(snapshot), origin.resolve(VERIFY_PATH + code));
    var file = storage.store(id, pdf);
    try {
      transactions.executeWithoutResult(transaction ->
          repository.record(
              id, idempotencyKey, facility, template, snapshot, file.id(), code, hash, context));
    } catch (DuplicateKeyException concurrent) {
      var first = transactions.execute(transaction -> repository.issued(tenant, idempotencyKey));
      if (first == null || first.isEmpty()) {
        throw concurrent;
      }
      return replay(first.get(), templateCode, hash);
    }
    return new Generated(id, code, file.downloadUrl());
  }

  private Generated replay(Issued issued, String templateCode, String hash) {
    if (!issued.documentType().equals(templateCode) || !issued.hash().equals(hash)) {
      throw new IdempotencyKeyReused();
    }
    return new Generated(issued.id(), issued.code(), storage.link(issued.id()));
  }

  /**
   * The fields a template may print: the request fields plus the hospital name and the document
   * number of the verification record, which always win over request fields of the same name.
   */
  static Map<String, String> printed(Snapshot snapshot) {
    var fields = new HashMap<>(snapshot.fields());
    if (snapshot.hospital() != null) {
      fields.put("hospital", snapshot.hospital());
    }
    if (snapshot.number() != null) {
      fields.put("documentNumber", snapshot.number());
    }
    return Map.copyOf(fields);
  }

  private static String hash(Snapshot snapshot) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(snapshot)));
    } catch (NoSuchAlgorithmException failure) {
      throw new IllegalStateException(failure);
    }
  }
}
