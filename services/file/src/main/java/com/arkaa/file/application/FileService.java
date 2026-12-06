package com.arkaa.file.application;

import com.arkaa.file.application.port.out.ContentInspectionPort;
import com.arkaa.file.application.port.out.DownloadAuditPort;
import com.arkaa.file.application.port.out.FileAccessPort;
import com.arkaa.file.application.port.out.FileAccessPort.Operation;
import com.arkaa.file.application.port.out.MetadataStorePort;
import com.arkaa.file.application.port.out.ObjectStorePort;
import com.arkaa.file.domain.FileMetadata;
import com.arkaa.file.domain.Status;
import com.arkaa.file.domain.Upload;
import com.arkaa.file.domain.UploadPolicy;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

public class FileService {
  private static final DateTimeFormatter OBJECT_MONTH =
      DateTimeFormatter.ofPattern("uuuu/MM").withZone(ZoneOffset.UTC);

  public record UploadLink(UUID fileId, SignedUrl url) {}

  private final MetadataStorePort metadata;
  private final ObjectStorePort storage;
  private final FileAccessPort access;
  private final DownloadAuditPort audit;
  private final ContentInspectionPort inspection;
  private final Clock clock;
  private final UuidV7 ids;
  private final Duration uploadExpiry;
  private final Duration downloadExpiry;
  private final Map<String, UploadPolicy> policies;

  public FileService(
      MetadataStorePort metadata,
      ObjectStorePort storage,
      FileAccessPort access,
      DownloadAuditPort audit,
      ContentInspectionPort inspection,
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
