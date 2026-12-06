package com.arkaa.file.domain;

import java.time.Instant;
import java.util.UUID;

public record FileMetadata(
    UUID id,
    UUID tenantId,
    String key,
    Upload upload,
    UUID createdBy,
    Instant createdAt,
    Status status,
    String objectVersion,
    String sha256) {}
