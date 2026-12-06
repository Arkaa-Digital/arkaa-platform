package com.arkaa.file.application.port.out;

import com.arkaa.file.domain.Upload;
import com.arkaa.platform.persistence.PersistenceContext;

@FunctionalInterface
public interface FileAccessPort {
  public enum Operation {
    UPLOAD,
    DOWNLOAD
  }

  void require(PersistenceContext context, Upload upload, Operation operation);
}
