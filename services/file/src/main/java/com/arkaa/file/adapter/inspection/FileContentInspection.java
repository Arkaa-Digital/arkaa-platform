package com.arkaa.file.adapter.inspection;

import com.arkaa.file.application.FileService.ContentInspection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.tika.Tika;

public class FileContentInspection implements ContentInspection {
  @FunctionalInterface
  public interface Scanner {
    boolean isClean(Path content) throws IOException;
  }

  private final Tika detector = new Tika();
  private final Scanner scanner;

  public FileContentInspection(Scanner scanner) {
    this.scanner = scanner;
  }

  @Override
  public boolean isClean(Path path) throws IOException {
    return scanner.isClean(path);
  }

  @Override
  public String mimeType(Path path) throws IOException {
    try (var input = Files.newInputStream(path)) {
      return detector.detect(input);
    }
  }
}
