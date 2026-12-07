CREATE TABLE file_service.file_store (
    id uuid CONSTRAINT pk_file_store PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    storage_key varchar(300) NOT NULL CONSTRAINT uk_file_store__storage_key UNIQUE,
    original_name varchar(200) NOT NULL,
    mime_type varchar(80) NOT NULL,
    size_bytes bigint NOT NULL CONSTRAINT ck_file_store__positive_size CHECK (size_bytes > 0),
    sha256 varchar(64) CONSTRAINT ck_file_store__sha256_format CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    retention_class varchar(20) NOT NULL CONSTRAINT ck_file_store__retention_class CHECK (retention_class IN
        ('CLINICAL', 'FINANCIAL', 'LEGAL', 'OPERATIONAL', 'TEMP')),
    retain_until date,
    owner_module varchar(10) NOT NULL,
    entity_type varchar(40),
    entity_id uuid,
    patient_id uuid,
    scan_status varchar(20) NOT NULL CONSTRAINT ck_file_store__scan_status CHECK (scan_status IN ('PENDING', 'AVAILABLE', 'QUARANTINED')),
    object_version text,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL,
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_file_store__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT ck_file_store__entity_reference CHECK ((entity_type IS NULL) = (entity_id IS NULL)),
    CONSTRAINT ck_file_store__settled_object CHECK ((scan_status = 'PENDING') = (object_version IS NULL)),
    CONSTRAINT ck_file_store__available_hash CHECK (scan_status <> 'AVAILABLE' OR sha256 IS NOT NULL)
);
SELECT file_service.enable_tenant_rls('file_service.file_store');
CREATE INDEX ix_file_store__tenant_id_owner_module_entity_type_entity_id ON file_service.file_store (tenant_id, owner_module, entity_type, entity_id);
COMMENT ON TABLE file_service.file_store IS 'Tenant-scoped metadata for stored file objects.';

SELECT install_row_audit_guard('file_store');
