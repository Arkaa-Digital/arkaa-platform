package com.arkaa.file.adapter.storage;

import com.arkaa.file.application.FileNotUploadedException;
import com.arkaa.file.application.SignedUrl;
import com.arkaa.file.application.port.out.ObjectStorePort;
import java.io.FilterInputStream;
import java.net.URI;
import java.time.Duration;
import java.util.stream.Collectors;
import software.amazon.awssdk.awscore.presigner.PresignedRequest;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

public class S3ObjectStore implements ObjectStorePort {
  private final S3Client client;
  private final S3Presigner presigner;
  private final String bucket;

  public S3ObjectStore(S3Client client, S3Presigner presigner, String bucket) {
    this.client = client;
    this.presigner = presigner;
    this.bucket = bucket;
  }

  @Override
  public SignedUrl signPut(String key, String mime, long size, Duration ttl) {
    var request =
        presigner.presignPutObject(spec ->
            spec.signatureDuration(ttl)
                .putObjectRequest(put ->
                    put.bucket(bucket)
                        .key(key)
                        .contentType(mime)
                        .contentLength(size)
                        .serverSideEncryption(ServerSideEncryption.AES256)));
    return signed(request, ttl);
  }

  @Override
  public SignedUrl signGet(String key, String version, Duration ttl) {
    var request =
        presigner.presignGetObject(spec ->
            spec.signatureDuration(ttl)
                .getObjectRequest(get ->
                    get.bucket(bucket)
                        .key(key)
                        .versionId(version)
                        .responseContentDisposition("attachment")));
    return signed(request, ttl);
  }

  @Override
  public StoredObject open(String key) {
    try {
      return readObject(key);
    } catch (NoSuchKeyException missing) {
      throw new FileNotUploadedException(missing);
    }
  }

  private StoredObject readObject(String key) {
    var input = client.getObject(get -> get.bucket(bucket).key(key));
    var response = input.response();
    return new StoredObject(
        response.versionId(),
        response.contentLength(),
        new FilterInputStream(input) {
          @Override
          public void close() {
            input.abort();
          }
        });
  }

  private static SignedUrl signed(PresignedRequest request, Duration ttl) {
    var headers =
        request.signedHeaders().entrySet().stream()
            .filter(header -> !header.getKey().equalsIgnoreCase("host"))
            .filter(header -> !header.getKey().equalsIgnoreCase("content-length"))
            .collect(
                Collectors.toUnmodifiableMap(
                    java.util.Map.Entry::getKey, java.util.Map.Entry::getValue));
    return new SignedUrl(URI.create(request.url().toExternalForm()), headers, ttl);
  }
}
