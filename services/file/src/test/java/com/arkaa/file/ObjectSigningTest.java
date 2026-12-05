package com.arkaa.file;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.file.adapter.storage.S3ObjectStore;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

class ObjectSigningTest {
  @Test
  void signsPutHeadersAndBindsGetToAStoredVersion() {
    try (var presigner =
        S3Presigner.builder()
            .region(Region.US_EAST_1)
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create("fixture-id", "fixture-key")))
            .endpointOverride(URI.create("https://objects.example.test"))
            .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
            .build()) {
      var store = new S3ObjectStore(null, presigner, "private-files");
      var upload = store.signPut("tenant/fixture", "application/pdf", 20, Duration.ofMinutes(5));
      assertTrue(upload.url().getPath().startsWith("/private-files/"));
      assertTrue(upload.url().getQuery().contains("X-Amz-Expires=300"));
      assertTrue(upload.headers().containsKey("content-type"));
      var download = store.signGet("tenant/fixture", "verified-version", Duration.ofSeconds(60));
      assertTrue(download.url().getQuery().contains("X-Amz-Expires=60"));
      assertTrue(download.url().getQuery().contains("versionId=verified-version"));
    }
  }
}
