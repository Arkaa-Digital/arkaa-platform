package com.arkaa.file.config;

import com.arkaa.file.adapter.inspection.FileContentInspection;
import com.arkaa.file.adapter.persistence.JdbcFileMetadata;
import com.arkaa.file.adapter.storage.S3ObjectStore;
import com.arkaa.file.application.FileService;
import com.arkaa.file.application.port.out.DownloadAuditPort;
import com.arkaa.file.application.port.out.FileAccessPort;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FileProperties.class)
public class FileConfiguration {
  @Bean
  S3Client fileStorageClient(FileProperties properties) {
    var builder = S3Client.builder().serviceConfiguration(storageConfiguration(properties));
    if (properties.region() != null) {
      builder.region(Region.of(properties.region()));
    }
    if (properties.endpoint() != null) {
      builder.endpointOverride(properties.endpoint());
    }
    return builder.build();
  }

  @Bean
  S3Presigner fileStoragePresigner(FileProperties properties) {
    var builder = S3Presigner.builder().serviceConfiguration(storageConfiguration(properties));
    if (properties.region() != null) {
      builder.region(Region.of(properties.region()));
    }
    if (properties.endpoint() != null) {
      builder.endpointOverride(properties.endpoint());
    }
    return builder.build();
  }

  @Bean
  FileService fileService(
      FileProperties properties,
      JdbcOperations jdbc,
      S3Client fileStorageClient,
      S3Presigner fileStoragePresigner,
      FileAccessPort access,
      DownloadAuditPort audit,
      FileContentInspection.Scanner scanner) {
    var clock = Clock.systemUTC();
    return new FileService(
        new JdbcFileMetadata(jdbc, clock),
        new S3ObjectStore(fileStorageClient, fileStoragePresigner, properties.bucket()),
        access,
        audit,
        new FileContentInspection(scanner),
        clock,
        properties.uploadExpiry(),
        properties.downloadExpiry(),
        properties.policies());
  }

  private static S3Configuration storageConfiguration(FileProperties properties) {
    return S3Configuration.builder().pathStyleAccessEnabled(properties.pathStyle()).build();
  }
}
