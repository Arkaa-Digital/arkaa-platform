package com.arkaa.document.adapter.storage;

import com.arkaa.file.application.SignedUrl;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;

/** Uploads to a signed HTTPS link; the signed headers are sent as signed, nothing else. */
public final class HttpUploader implements ObjectStorePdfStorage.Uploader {
  private static final Set<String> RESTRICTED = Set.of("host", "content-length");
  private final HttpClient client;

  public HttpUploader(HttpClient client) {
    this.client = client;
  }

  public static HttpUploader create() {
    return new HttpUploader(
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build());
  }

  @Override
  public void put(SignedUrl target, byte[] body) throws IOException {
    var request =
        HttpRequest.newBuilder(target.url())
            .timeout(Duration.ofSeconds(20))
            .PUT(HttpRequest.BodyPublishers.ofByteArray(body));
    target
        .headers()
        .forEach(
            (name, values) -> {
              if (!RESTRICTED.contains(name.toLowerCase(java.util.Locale.ROOT))) {
                values.forEach(value -> request.header(name, value));
              }
            });
    try {
      var response = client.send(request.build(), HttpResponse.BodyHandlers.discarding());
      if (response.statusCode() / 100 != 2) {
        throw new IOException("Upload refused with status " + response.statusCode());
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IOException("Upload interrupted", interrupted);
    }
  }
}
