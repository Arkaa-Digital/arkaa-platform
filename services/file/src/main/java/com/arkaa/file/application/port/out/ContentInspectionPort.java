package com.arkaa.file.application.port.out;

import java.io.IOException;
import java.nio.file.Path;

public interface ContentInspectionPort {
  boolean isClean(Path path) throws IOException;

  String mimeType(Path path) throws IOException;
}
