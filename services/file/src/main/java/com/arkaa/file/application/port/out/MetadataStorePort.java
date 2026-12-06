package com.arkaa.file.application.port.out;

import com.arkaa.file.domain.FileMetadata;
import java.util.Optional;
import java.util.UUID;

public interface MetadataStorePort {
  void insert(FileMetadata file);

  Optional<FileMetadata> find(UUID id);

  FileMetadata settle(FileMetadata file);
}
