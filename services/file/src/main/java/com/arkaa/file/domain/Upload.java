package com.arkaa.file.domain;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

public record Upload(
    UUID facilityId,
    String ownerModule,
    String entityType,
    UUID entityId,
    UUID patientId,
    String originalName,
    String mimeType,
    long sizeBytes,
    Retention retention,
    LocalDate retainUntil) {
  public Upload {
    Objects.requireNonNull(facilityId);
    Objects.requireNonNull(retention);
    if (ownerModule == null
        || !ownerModule.matches("[a-z][a-z0-9-]{0,9}")
        || originalName == null
        || originalName.isBlank()
        || originalName.length() > 200
        || originalName.chars().anyMatch(Character::isISOControl)
        || (entityType == null) != (entityId == null)
        || entityType != null && (entityType.isBlank() || entityType.length() > 40)
        || sizeBytes < 1
        || mimeType == null
        || mimeType.length() > 80) {
      throw new IllegalArgumentException("Invalid file metadata");
    }
  }
}
