package com.arkaa.platform.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

@MappedSuperclass
public abstract class AuditedEntity {
  @Column(name = "tenant_id", nullable = false, updatable = false)
  private UUID tenantId;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "created_by", nullable = false, updatable = false)
  private UUID createdBy;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  @Column(name = "updated_by", nullable = false)
  private UUID updatedBy;

  @Version private long version;

  @PrePersist
  private void createAudit() {
    var context = PersistenceContext.require();
    tenantId = context.tenant().tenantId();
    createdAt = Instant.now();
    createdBy = context.actorId();
    updatedAt = createdAt;
    updatedBy = createdBy;
  }

  @PreUpdate
  private void updateAudit() {
    updatedAt = Instant.now();
    updatedBy = PersistenceContext.require().actorId();
  }

  public UUID tenantId() {
    return tenantId;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public UUID createdBy() {
    return createdBy;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  public UUID updatedBy() {
    return updatedBy;
  }

  public long version() {
    return version;
  }
}
