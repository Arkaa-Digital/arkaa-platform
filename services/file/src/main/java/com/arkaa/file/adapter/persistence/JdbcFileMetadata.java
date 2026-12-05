package com.arkaa.file.adapter.persistence;

import com.arkaa.file.application.FileService.FileMetadata;
import com.arkaa.file.application.FileService.MetadataStore;
import com.arkaa.file.application.FileService.Retention;
import com.arkaa.file.application.FileService.Status;
import com.arkaa.file.application.FileService.Upload;
import com.arkaa.platform.persistence.PersistenceContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;

public class JdbcFileMetadata implements MetadataStore {
  private final JdbcOperations jdbc;
  private final Clock clock;

  public JdbcFileMetadata(JdbcOperations jdbc, Clock clock) {
    this.jdbc = jdbc;
    this.clock = clock;
  }

  @Override
  public void insert(FileMetadata file) {
    var upload = file.upload();
    var timestamp = Timestamp.from(file.createdAt());
    jdbc.update(
        """
        insert into fileservice.file_store
          (id, tenant_id, facility_id, storage_key, original_name, mime_type, size_bytes,
           retention_class, retain_until, owner_module, entity_type, entity_id, patient_id,
           scan_status, created_at, created_by, updated_at, updated_by)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?)
        """,
        file.id(),
        file.tenantId(),
        upload.facilityId(),
        file.key(),
        upload.originalName(),
        upload.mimeType(),
        upload.sizeBytes(),
        upload.retention().name(),
        upload.retainUntil(),
        upload.ownerModule(),
        upload.entityType(),
        upload.entityId(),
        upload.patientId(),
        timestamp,
        file.createdBy(),
        timestamp,
        file.createdBy());
  }

  @Override
  public Optional<FileMetadata> find(UUID id) {
    return jdbc
        .query("select * from fileservice.file_store where id = ?", JdbcFileMetadata::read, id)
        .stream()
        .findFirst();
  }

  @Override
  public FileMetadata settle(FileMetadata file) {
    var changed =
        jdbc.update(
            """
            update fileservice.file_store set scan_status = ?, object_version = ?, sha256 = ?,
              updated_at = ?, updated_by = ?, version = version + 1
            where id = ? and scan_status = 'PENDING'
            """,
            file.status().name(),
            file.objectVersion(),
            file.sha256(),
            Timestamp.from(clock.instant()),
            PersistenceContext.require().actorId(),
            file.id());
    return changed == 1 ? file : find(file.id()).orElseThrow();
  }

  private static FileMetadata read(ResultSet row, int index) throws SQLException {
    var upload =
        new Upload(
            row.getObject("facility_id", UUID.class),
            row.getString("owner_module"),
            row.getString("entity_type"),
            row.getObject("entity_id", UUID.class),
            row.getObject("patient_id", UUID.class),
            row.getString("original_name"),
            row.getString("mime_type"),
            row.getLong("size_bytes"),
            Retention.valueOf(row.getString("retention_class")),
            row.getObject("retain_until", LocalDate.class));
    return new FileMetadata(
        row.getObject("id", UUID.class),
        row.getObject("tenant_id", UUID.class),
        row.getString("storage_key"),
        upload,
        row.getObject("created_by", UUID.class),
        row.getTimestamp("created_at").toInstant(),
        Status.valueOf(row.getString("scan_status")),
        row.getString("object_version"),
        row.getString("sha256"));
  }
}
