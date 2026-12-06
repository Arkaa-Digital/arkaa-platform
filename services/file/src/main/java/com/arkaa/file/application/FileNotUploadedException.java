package com.arkaa.file.application;

public class FileNotUploadedException extends IllegalStateException {
  public FileNotUploadedException(Throwable cause) {
    super("File has not been uploaded yet", cause);
  }
}
