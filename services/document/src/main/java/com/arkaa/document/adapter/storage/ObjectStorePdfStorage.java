package com.arkaa.document.adapter.storage;

import com.arkaa.document.application.DocumentService.PdfStorage;
import com.arkaa.document.application.DocumentService.StoredPdf;
import com.arkaa.file.application.SignedUrl;
import com.arkaa.file.application.port.out.ObjectStorePort;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/**
 * Keeps rendered PDFs in the document service's private bucket through the file module's object
 * store adapter (signed upload) and answers a signed download link valid for 60 seconds (CORE-046).
 * Any storage failure throws, so the caller records no document.
 */
public final class ObjectStorePdfStorage implements PdfStorage {
  public static final String MIME = "application/pdf";
  public static final Duration UPLOAD_VALIDITY = Duration.ofSeconds(60);
  public static final Duration DOWNLOAD_VALIDITY = Duration.ofSeconds(60);

  /** Sends the bytes to a signed upload link. */
  @FunctionalInterface
  public interface Uploader {
    void put(SignedUrl target, byte[] body) throws IOException;
  }

  public static final class StorageFailed extends RuntimeException {
    public StorageFailed(String message, Throwable cause) {
      super(message, cause);
    }
  }

  private final ObjectStorePort store;
  private final Uploader uploader;

  public ObjectStorePdfStorage(ObjectStorePort store, Uploader uploader) {
    this.store = Objects.requireNonNull(store);
    this.uploader = Objects.requireNonNull(uploader)::put;
  }

  static String key(UUID documentId) {
    return "documents/" + documentId + ".pdf";
  }

  @Override
  public StoredPdf store(UUID documentId, byte[] pdf) {
    Objects.requireNonNull(documentId);
    if (pdf == null || pdf.length == 0) {
      throw new IllegalArgumentException("A rendered PDF is required");
    }
    var key = key(documentId);
    try {
      var upload = store.signPut(key, MIME, pdf.length, UPLOAD_VALIDITY);
      requireHttps(upload);
      uploader.put(upload, pdf);
      var download = store.signGet(key, null, DOWNLOAD_VALIDITY);
      requireHttps(download);
      return new StoredPdf(documentId, download.url());
    } catch (IOException | RuntimeException failure) {
      throw new StorageFailed("The rendered document could not be stored", failure);
    }
  }

  @Override
  public URI link(UUID documentId) {
    Objects.requireNonNull(documentId);
    try {
      var download = store.signGet(key(documentId), null, DOWNLOAD_VALIDITY);
      requireHttps(download);
      return download.url();
    } catch (RuntimeException failure) {
      throw new StorageFailed("The stored document could not be linked", failure);
    }
  }

  private static void requireHttps(SignedUrl url) {
    if (url == null || url.url() == null || !"https".equals(url.url().getScheme())) {
      throw new IllegalStateException("Signed storage links must use HTTPS");
    }
  }
}
