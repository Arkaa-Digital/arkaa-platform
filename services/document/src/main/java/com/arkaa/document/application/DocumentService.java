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
import java.util.UUID;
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

  public static final class TemplateNotFound extends RuntimeException {
    public TemplateNotFound() {
      super("No published template matches the requested code, language and facility");
    }
  }

  public interface Repository {
    void publish(UUID id, Template template, PersistenceContext context);

    Published active(String code, String language, UUID facility, UUID tenant);

    void record(
        UUID id,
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
  public Generated generate(
      String templateCode, String language, UUID facility, Snapshot snapshot) {
    var context = PersistenceContext.require();
    var template =
        Objects.requireNonNull(
            transactions.execute(transaction ->
                repository.active(templateCode, language, facility, context.tenant().tenantId())));
    var id = ids.generate();
    var token = new byte[15];
    RANDOM.nextBytes(token);
    var code = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    var hash = hash(snapshot);
    var pdf = renderer.render(template, printed(snapshot), origin.resolve(VERIFY_PATH + code));
    var file = storage.store(id, pdf);
    transactions.executeWithoutResult(transaction ->
        repository.record(id, facility, template, snapshot, file.id(), code, hash, context));
    return new Generated(id, code, file.downloadUrl());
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
