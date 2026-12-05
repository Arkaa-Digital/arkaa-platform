package com.arkaa.file.config;

import com.arkaa.file.application.FileService.UploadPolicy;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("arkaa.file")
public record FileProperties(
    String bucket,
    String region,
    URI endpoint,
    boolean pathStyle,
    @DefaultValue("5m") Duration uploadExpiry,
    @DefaultValue("60s") Duration downloadExpiry,
    Map<String, UploadPolicy> policies) {
  public FileProperties {
    if (bucket == null || bucket.isBlank()) {
      throw new IllegalArgumentException("A private storage bucket is required");
    }
    validateExpiry(uploadExpiry);
    validateExpiry(downloadExpiry);
    policies = policies == null ? Map.of() : Map.copyOf(policies);
  }

  private static void validateExpiry(Duration expiry) {
    if (expiry.compareTo(Duration.ofSeconds(1)) < 0
        || expiry.compareTo(Duration.ofDays(7)) > 0
        || expiry.getNano() != 0) {
      throw new IllegalArgumentException(
          "Signed URL expiry must be in whole seconds from 1 second through 7 days");
    }
  }
}
