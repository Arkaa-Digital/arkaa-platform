package com.arkaa.file.application;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Transactional;

public class FileService {
  private static final DateTimeFormatter OBJECT_MONTH =
      DateTimeFormatter.ofPattern("uuuu/MM").withZone(ZoneOffset.UTC);

  public enum Status {
    PENDING,
    AVAILABLE,
    QUARANTINED
  }

  public enum Retention {
    CLINICAL,
    FINANCIAL,
    LEGAL,
    OPERATIONAL,
    TEMP
  }

  public enum Operation {
    UPLOAD,
    DOWNLOAD
  }

  public record Upload(
      UUID facilityId,
      String ownerModule,
      String entityType,
      UUID entityId,
      UUID patientId,
      String originalName,
      String mimeType,
      long sizeBytes,
      Retention retention,
      LocalDate retainUntil) {
    public Upload {
      Objects.requireNonNull(facilityId);
      Objects.requireNonNull(retention);
      if (ownerModule == null
          || !ownerModule.matches("[a-z][a-z0-9-]{0,9}")
          || originalName == null
          || originalName.isBlank()
          || originalName.length() > 200
          || originalName.chars().anyMatch(Character::isISOControl)
          || (entityType == null) != (entityId == null)
          || entityType != null && (entityType.isBlank() || entityType.length() > 40)
          || sizeBytes < 1
          || mimeType == null
          || mimeType.length() > 80) {
        throw new IllegalArgumentException("Invalid file metadata");
      }
    }
  }

  public record FileMetadata(
      UUID id,
      UUID tenantId,
      String key,
      Upload upload,
      UUID createdBy,
      Instant createdAt,
      Status status,
      String objectVersion,
      String sha256) {}

  public record UploadPolicy(Set<String> mimeTypes, long maxBytes) {
    public UploadPolicy {
      mimeTypes = Set.copyOf(mimeTypes);
      if (mimeTypes.isEmpty() || maxBytes < 1) {
        throw new IllegalArgumentException(
            "An upload policy requires MIME types and a positive size limit");
      }
    }
  }

  public record SignedUrl(URI url, Map<String, List<String>> headers, Duration validFor) {
    public SignedUrl {
      headers =
          headers.entrySet().stream()
              .collect(
                  Collectors.toUnmodifiableMap(
                      Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
    }
  }

  public record UploadLink(UUID fileId, SignedUrl url) {}

  public interface MetadataStore {
    void insert(FileMetadata file);

    Optional<FileMetadata> find(UUID id);

    FileMetadata settle(FileMetadata file);
  }

  public interface ObjectStore {
    record StoredObject(String version, long size, InputStream body) implements AutoCloseable {
      @Override
      public void close() throws IOException {
        body.close();
      }
    }

    SignedUrl signPut(String key, String mime, long size, Duration ttl);

    SignedUrl signGet(String key, String version, Duration ttl);

    StoredObject open(String key);
  }

  @FunctionalInterface
  public interface Access {
    void require(PersistenceContext context, Upload upload, Operation operation);
  }

  @FunctionalInterface
  public interface DownloadAudit {
    void record(FileMetadata file);
  }

  public interface ContentInspection {
    boolean isClean(Path path) throws IOException;

    String mimeType(Path path) throws IOException;
  }

  private final MetadataStore metadata;
  private final ObjectStore storage;
  private final Access access;
  private final DownloadAudit audit;
  private final ContentInspection inspection;
  private final Clock clock;
  private final UuidV7 ids;
  private final Duration uploadExpiry;
  private final Duration downloadExpiry;
  private final Map<String, UploadPolicy> policies;

  public FileService(
      MetadataStore metadata,
      ObjectStore storage,
      Access access,
      DownloadAudit audit,
      ContentInspection inspection,
      Clock clock,
      Duration uploadExpiry,
      Duration downloadExpiry,
      Map<String, UploadPolicy> policies) {
    this.metadata = metadata;
    this.storage = storage;
    this.access = access;
    this.audit = audit;
    this.inspection = inspection;
    this.clock = clock;
    this.ids = new UuidV7(clock);
    this.uploadExpiry = uploadExpiry;
    this.downloadExpiry = downloadExpiry;
    this.policies = Map.copyOf(policies);
  }

  @Transactional
  public UploadLink initiate(Upload upload) {
    var context = PersistenceContext.require();
    access.require(context, upload, Operation.UPLOAD);
    var policy = policies.get(upload.ownerModule());
    if (policy == null || !policy.mimeTypes().contains(upload.mimeType())) {
      throw new IllegalArgumentException("MIME type is not allowed for the owner module");
    }
    if (upload.sizeBytes() > policy.maxBytes()) {
      throw new IllegalArgumentException(
          "File exceeds the owner module limit of " + policy.maxBytes() + " bytes");
    }
    var id = ids.generate();
    var now = clock.instant();
    var tenant = context.tenant().tenantId();
    var key =
        "tenant/" + tenant + "/" + upload.ownerModule() + "/" + OBJECT_MONTH.format(now) + "/" + id;
    var link = storage.signPut(key, upload.mimeType(), upload.sizeBytes(), uploadExpiry);
    metadata.insert(
        new FileMetadata(
            id, tenant, key, upload, context.actorId(), now, Status.PENDING, null, null));
    return new UploadLink(id, link);
  }

  @Transactional
  public FileMetadata complete(UUID id) {
    var file = find(id, Operation.UPLOAD);
    if (file.status() != Status.PENDING) {
      return file;
    }
    try (var object = storage.open(file.key())) {
      if (object.version() == null
          || object.version().isBlank()
          || object.version().equals("null")) {
        throw new IllegalStateException("File storage must provide an immutable version");
      }
      if (object.size() != file.upload().sizeBytes()) {
        return settle(file, Status.QUARANTINED, object.version(), null);
      }
      var temp = Files.createTempFile("file-inspection-", ".bin");
      try {
        var digest = copyAndHash(object.body(), temp, object.size());
        var accepted =
            digest != null
                && inspection.isClean(temp)
                && file.upload().mimeType().equals(inspection.mimeType(temp));
        return settle(
            file, accepted ? Status.AVAILABLE : Status.QUARANTINED, object.version(), digest);
      } finally {
        Files.deleteIfExists(temp);
      }
    } catch (IOException error) {
      throw new UncheckedIOException("Unable to inspect the uploaded file", error);
    }
  }

  @Transactional
  public SignedUrl download(UUID id) {
    var file = find(id, Operation.DOWNLOAD);
    if (file.status() != Status.AVAILABLE) {
      throw new IllegalStateException(
          file.status() == Status.QUARANTINED
              ? "File failed security check"
              : "File is pending inspection");
    }
    var link = storage.signGet(file.key(), file.objectVersion(), downloadExpiry);
    if (file.upload().patientId() != null) {
      audit.record(file);
    }
    return link;
  }

  private FileMetadata find(UUID id, Operation operation) {
    var context = PersistenceContext.require();
    var file =
        metadata
            .find(id)
            .filter(row -> row.tenantId().equals(context.tenant().tenantId()))
            .orElseThrow(() -> new IllegalArgumentException("File does not exist"));
    access.require(context, file.upload(), operation);
    return file;
  }

  private FileMetadata settle(FileMetadata file, Status status, String version, String hash) {
    return metadata.settle(
        new FileMetadata(
            file.id(),
            file.tenantId(),
            file.key(),
            file.upload(),
            file.createdBy(),
            file.createdAt(),
            status,
            version,
            hash));
  }

  private static String copyAndHash(InputStream input, Path temp, long expectedSize)
      throws IOException {
    var digest = sha256();
    var buffer = new byte[8192];
    var remaining = expectedSize;
    try (var output = Files.newOutputStream(temp)) {
      while (remaining > 0) {
        int count = input.read(buffer, 0, (int) Math.min(remaining, buffer.length));
        if (count < 0) {
          return null;
        }
        output.write(buffer, 0, count);
        digest.update(buffer, 0, count);
        remaining -= count;
      }
    }
    return input.read() == -1 ? HexFormat.of().formatHex(digest.digest()) : null;
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException error) {
      throw new IllegalStateException(error);
    }
  }
}
