package com.arkaa.file.application.port.out;

import com.arkaa.file.domain.FileMetadata;

@FunctionalInterface
public interface DownloadAuditPort {
  void record(FileMetadata file);
}
