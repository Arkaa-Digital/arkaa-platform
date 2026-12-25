package com.arkaa.document.adapter.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.file.application.SignedUrl;
import com.arkaa.file.application.port.out.ObjectStorePort;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ObjectStorePdfStorageTest {
  private static final UUID ID = UUID.fromString("0193f1a2-0000-7000-8000-000000000001");
  private static final byte[] PDF = {'%', 'P', 'D', 'F'};

  static class FakeStore implements ObjectStorePort {
    final List<String> calls = new ArrayList<>();
    String scheme = "https";
    Duration getTtl;
    Duration putTtl;
    String putMime;
    long putSize;

    @Override
    public SignedUrl signPut(String key, String mime, long size, Duration ttl) {
      calls.add("put " + key);
      putTtl = ttl;
      putMime = mime;
      putSize = size;
      return new SignedUrl(URI.create(scheme + "://store.test/" + key + "?sig=up"), Map.of(), ttl);
    }

    @Override
    public SignedUrl signGet(String key, String version, Duration ttl) {
      calls.add("get " + key);
      getTtl = ttl;
      return new SignedUrl(
          URI.create(scheme + "://store.test/" + key + "?sig=down"), Map.of(), ttl);
    }

    @Override
    public StoredObject open(String key) {
      throw new UnsupportedOperationException();
    }
  }

  @Test
  void uploadsThroughSignedLinkAndAnswersSixtySecondDownload() {
    var store = new FakeStore();
    byte[][] sent = new byte[1][];
    var stored = new ObjectStorePdfStorage(store, (target, body) -> sent[0] = body).store(ID, PDF);

    assertEquals(ID, stored.id());
    assertEquals(
        URI.create("https://store.test/documents/" + ID + ".pdf?sig=down"), stored.downloadUrl());
    assertEquals(Duration.ofSeconds(60), store.getTtl);
    assertEquals(Duration.ofSeconds(60), store.putTtl);
    assertEquals("application/pdf", store.putMime);
    assertEquals(PDF.length, store.putSize);
    assertArrayEquals(PDF, sent[0]);
    assertEquals(
        List.of("put documents/" + ID + ".pdf", "get documents/" + ID + ".pdf"), store.calls);
  }

  @Test
  void uploadFailureAnswersNoLink() {
    var store = new FakeStore();
    var storage =
        new ObjectStorePdfStorage(
            store,
            (target, body) -> {
              throw new IOException("refused");
            });
    assertThrows(ObjectStorePdfStorage.StorageFailed.class, () -> storage.store(ID, PDF));
    assertNull(store.getTtl);
  }

  @Test
  void signingFailureIsAStorageFailure() {
    var store =
        new FakeStore() {
          @Override
          public SignedUrl signPut(String key, String mime, long size, Duration ttl) {
            throw new IllegalStateException("bucket unavailable");
          }
        };
    var storage = new ObjectStorePdfStorage(store, (target, body) -> {});
    assertThrows(ObjectStorePdfStorage.StorageFailed.class, () -> storage.store(ID, PDF));
  }

  @Test
  void refusesPlainHttpLinks() {
    var store = new FakeStore();
    store.scheme = "http";
    boolean[] uploaded = {false};
    var storage = new ObjectStorePdfStorage(store, (target, body) -> uploaded[0] = true);
    assertThrows(ObjectStorePdfStorage.StorageFailed.class, () -> storage.store(ID, PDF));
    assertTrue(!uploaded[0]);
  }

  @Test
  void refusesAnEmptyDocument() {
    var storage = new ObjectStorePdfStorage(new FakeStore(), (target, body) -> {});
    assertThrows(IllegalArgumentException.class, () -> storage.store(ID, new byte[0]));
  }

  @Test
  void linksAStoredDocumentAgainForSixtySecondsWithoutUploading() {
    var store = new FakeStore();
    var storage = new ObjectStorePdfStorage(store, (target, body) -> {});
    assertEquals(
        URI.create("https://store.test/documents/" + ID + ".pdf?sig=down"), storage.link(ID));
    assertEquals(List.of("get documents/" + ID + ".pdf"), store.calls);
    assertEquals(Duration.ofSeconds(60), store.getTtl);
  }

  @Test
  void refusesAPlainHttpLinkForAStoredDocument() {
    var store = new FakeStore();
    store.scheme = "http";
    var storage = new ObjectStorePdfStorage(store, (target, body) -> {});
    assertThrows(ObjectStorePdfStorage.StorageFailed.class, () -> storage.link(ID));
  }
}
