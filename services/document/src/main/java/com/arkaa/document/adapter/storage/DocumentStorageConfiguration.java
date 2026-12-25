package com.arkaa.document.adapter.storage;

import com.arkaa.document.application.DocumentService.PdfStorage;
import com.arkaa.file.adapter.storage.S3ObjectStore;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * CORE-046: rendered PDFs go to the document service's own private bucket through the file
 * module's object store adapter. No file service endpoint is called.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DocumentStorageConfiguration.StorageProperties.class)
public class DocumentStorageConfiguration {

  @ConfigurationProperties("arkaa.document.storage")
  public record StorageProperties(String bucket, String region, URI endpoint, boolean pathStyle) {
    public StorageProperties {
      if (bucket == null || bucket.isBlank()) {
        throw new IllegalArgumentException("A private document storage bucket is required");
      }
      if (endpoint != null && !"https".equals(endpoint.getScheme())) {
        throw new IllegalArgumentException("The document storage endpoint must use HTTPS");
      }
    }
  }

  @Bean
  PdfStorage pdfStorage(StorageProperties properties) {
    var settings = S3Configuration.builder().pathStyleAccessEnabled(properties.pathStyle()).build();
    var client = S3Client.builder().serviceConfiguration(settings);
    var presigner = S3Presigner.builder().serviceConfiguration(settings);
    if (properties.region() != null) {
      client.region(Region.of(properties.region()));
      presigner.region(Region.of(properties.region()));
    }
    if (properties.endpoint() != null) {
      client.endpointOverride(properties.endpoint());
      presigner.endpointOverride(properties.endpoint());
    }
    var store = new S3ObjectStore(client.build(), presigner.build(), properties.bucket());
    return new ObjectStorePdfStorage(store, HttpUploader.create());
  }
}
