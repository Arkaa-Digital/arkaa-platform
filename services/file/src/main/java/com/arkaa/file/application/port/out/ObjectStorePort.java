package com.arkaa.file.application.port.out;

import com.arkaa.file.application.SignedUrl;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;

public interface ObjectStorePort {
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
