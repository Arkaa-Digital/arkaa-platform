package com.arkaa.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.file.adapter.inspection.FileContentInspection;
import com.arkaa.file.application.FileService;
import com.arkaa.file.application.SignedUrl;
import com.arkaa.file.application.port.out.MetadataStorePort;
import com.arkaa.file.application.port.out.ObjectStorePort;
import com.arkaa.file.config.FileProperties;
import com.arkaa.file.domain.FileMetadata;
import com.arkaa.file.domain.Retention;
import com.arkaa.file.domain.Status;
import com.arkaa.file.domain.Upload;
import com.arkaa.file.domain.UploadPolicy;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceContext;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class FileServiceTest {
  private static final byte[] PDF = "%PDF-1.7\nsynthetic".getBytes(StandardCharsets.UTF_8);
  private final TenantContext tenant = new TenantContext(UUID.randomUUID());
  private final UUID actor = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private final UUID entity = UUID.randomUUID();
  private final Clock clock = Clock.fixed(Instant.parse("2026-12-05T00:00:00Z"), ZoneOffset.UTC);
  private final Storage storage = new Storage();
  private final Map<UUID, FileMetadata> rows = new HashMap<>();
  private final AtomicBoolean downloadAudited = new AtomicBoolean();
  private boolean allowed = true;
  private boolean clean = true;

  @Test
  void rejectsMismatchedMimeAndOversizeBeforeSigning() {
    run(() -> {
      var service = service();
      assertThrows(
          IllegalArgumentException.class,
          () -> service.initiate(request("patient", "application/pdf", 2_000_001)));
      assertThrows(
          IllegalArgumentException.class,
          () -> service.initiate(request("patient", "text/html", 200)));
      assertThrows(
          IllegalArgumentException.class,
          () -> service.initiate(request("unknown", "application/pdf", 200)));
      assertTrue(rows.isEmpty());
      assertFalse(storage.uploadSigned);
    });
  }

  @Test
  void signsOnlyTheVerifiedVersionAndAuditsAuthorizedDownload() {
    run(() -> {
      var service = service();
      var upload = service.initiate(request("patient", "application/pdf", PDF.length));
      assertEquals(Duration.ofMinutes(5), upload.url().validFor());
      assertTrue(
          rows.get(upload.fileId())
              .key()
              .startsWith("tenant/" + tenant.tenantId() + "/patient/2026/12/"));
      assertThrows(IllegalStateException.class, () -> service.download(upload.fileId()));
      assertEquals(Status.AVAILABLE, service.complete(upload.fileId()).status());
      assertEquals(64, rows.get(upload.fileId()).sha256().length());
      allowed = false;
      assertThrows(SecurityException.class, () -> service.download(upload.fileId()));
      assertFalse(downloadAudited.get());
      allowed = true;
      storage.version = "new-uninspected-version";
      assertEquals(Duration.ofSeconds(60), service.download(upload.fileId()).validFor());
      assertEquals("verified-version", storage.signedVersion);
      assertTrue(downloadAudited.get());
    });
  }

  @Test
  void quarantinesAnUploadRejectedByTheScanner() {
    run(() -> {
      var service = service();
      clean = false;
      var upload = service.initiate(request("patient", "application/pdf", PDF.length));
      assertEquals(Status.QUARANTINED, service.complete(upload.fileId()).status());
      assertThrows(IllegalStateException.class, () -> service.download(upload.fileId()));
    });
  }

  @Test
  void quarantinesContentThatDoesNotMatchDeclaredType() {
    run(() -> {
      var service = service();
      storage.content = "plain text".getBytes(StandardCharsets.UTF_8);
      var upload = service.initiate(request("patient", "application/pdf", storage.content.length));
      assertEquals(Status.QUARANTINED, service.complete(upload.fileId()).status());
      assertThrows(IllegalStateException.class, () -> service.download(upload.fileId()));
    });
  }

  @Test
  void quarantinesUploadsWithMismatchedSize() {
    run(() -> {
      var service = service();
      var upload = service.initiate(request("patient", "application/pdf", PDF.length + 1));
      assertEquals(Status.QUARANTINED, service.complete(upload.fileId()).status());
    });
  }

  @Test
  void rejectsInvalidMetadataAndEmptyPolicies() {
    assertThrows(
        IllegalArgumentException.class, () -> request("../patient", "application/pdf", 10));
    assertThrows(IllegalArgumentException.class, () -> new UploadPolicy(Set.of(), 10));
  }

  @Test
  void bindsExpiryDefaultsAndOverrides() {
    var defaults = properties(Map.of("arkaa.file.bucket", "private-files"));
    assertEquals(Duration.ofMinutes(5), defaults.uploadExpiry());
    assertEquals(Duration.ofSeconds(60), defaults.downloadExpiry());
    var overrides =
        properties(
            Map.of(
                "arkaa.file.bucket",
                "private-files",
                "arkaa.file.upload-expiry",
                "2m",
                "arkaa.file.download-expiry",
                "35s"));
    assertEquals(Duration.ofMinutes(2), overrides.uploadExpiry());
    assertEquals(Duration.ofSeconds(35), overrides.downloadExpiry());
  }

  private static FileProperties properties(Map<String, String> values) {
    return new Binder(new MapConfigurationPropertySource(values))
        .bind("arkaa.file", Bindable.of(FileProperties.class))
        .get();
  }

  private Upload request(String owner, String mime, long size) {
    return new Upload(
        facility,
        owner,
        "patient-document",
        entity,
        entity,
        "report.pdf",
        mime,
        size,
        Retention.CLINICAL,
        null);
  }

  private void run(Runnable action) {
    PersistenceContext.run(tenant, actor, action);
  }

  private FileService service() {
    return new FileService(
        new MetadataStorePort() {
          public void insert(FileMetadata file) {
            rows.put(file.id(), file);
          }

          public Optional<FileMetadata> find(UUID id) {
            return Optional.ofNullable(rows.get(id));
          }

          public FileMetadata settle(FileMetadata file) {
            rows.put(file.id(), file);
            return file;
          }
        },
        storage,
        (context, upload, operation) -> {
          if (!allowed) {
            throw new SecurityException("Access denied");
          }
        },
        file -> downloadAudited.set(true),
        new FileContentInspection(path -> clean),
        clock,
        Duration.ofMinutes(5),
        Duration.ofSeconds(60),
        Map.of("patient", new UploadPolicy(Set.of("application/pdf"), 2_000_000)));
  }

  private static class Storage implements ObjectStorePort {
    private boolean uploadSigned;
    private byte[] content = PDF;
    private String version = "verified-version";
    private String signedVersion;

    public SignedUrl signPut(String key, String mime, long size, Duration ttl) {
      uploadSigned = true;
      return new SignedUrl(URI.create("https://files.example.test/upload"), Map.of(), ttl);
    }

    public SignedUrl signGet(String key, String versionId, Duration ttl) {
      signedVersion = versionId;
      return new SignedUrl(URI.create("https://files.example.test/download"), Map.of(), ttl);
    }

    public StoredObject open(String key) {
      return new StoredObject(version, content.length, new ByteArrayInputStream(content));
    }
  }
}
