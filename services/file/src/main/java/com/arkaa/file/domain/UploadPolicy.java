package com.arkaa.file.domain;

import java.util.Set;

public record UploadPolicy(Set<String> mimeTypes, long maxBytes) {
  public UploadPolicy {
    mimeTypes = Set.copyOf(mimeTypes);
    if (mimeTypes.isEmpty() || maxBytes < 1) {
      throw new IllegalArgumentException(
          "An upload policy requires MIME types and a positive size limit");
    }
  }
}
