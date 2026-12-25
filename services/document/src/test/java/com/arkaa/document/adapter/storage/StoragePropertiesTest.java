package com.arkaa.document.adapter.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.document.adapter.storage.DocumentStorageConfiguration.StorageProperties;
import java.net.URI;
import org.junit.jupiter.api.Test;

class StoragePropertiesTest {
  @Test
  void requiresAPrivateBucket() {
    assertThrows(
        IllegalArgumentException.class, () -> new StorageProperties(null, null, null, false));
    assertThrows(
        IllegalArgumentException.class, () -> new StorageProperties(" ", null, null, false));
  }

  @Test
  void requiresAnHttpsEndpoint() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new StorageProperties(
                "documents", "ap-south-1", URI.create("http://minio:9000"), true));
    var accepted =
        new StorageProperties("documents", "ap-south-1", URI.create("https://minio:9000"), true);
    assertEquals("documents", accepted.bucket());
  }

  @Test
  void buildsTheStorageFromSettings() {
    var storage =
        new DocumentStorageConfiguration()
            .pdfStorage(
                new StorageProperties(
                    "documents", "ap-south-1", URI.create("https://store.test"), true));
    assertEquals(ObjectStorePdfStorage.class, storage.getClass());
  }
}
