CREATE TABLE file_service.file_store (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    storage_key varchar(300) NOT NULL UNIQUE,
    original_name varchar(200) NOT NULL,
    mime_type varchar(80) NOT NULL,
    size_bytes bigint NOT NULL CHECK (size_bytes > 0),
    sha256 varchar(64) CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    retention_class varchar(20) NOT NULL CHECK (retention_class IN
        ('CLINICAL', 'FINANCIAL', 'LEGAL', 'OPERATIONAL', 'TEMP')),
    retain_until date,
    owner_module varchar(10) NOT NULL,
    entity_type varchar(40),
    entity_id uuid,
    patient_id uuid,
    scan_status varchar(20) NOT NULL CHECK (scan_status IN ('PENDING', 'AVAILABLE', 'QUARANTINED')),
    object_version text,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL,
    updated_by uuid NOT NULL,
    version integer NOT NULL DEFAULT 0,
    CHECK ((entity_type IS NULL) = (entity_id IS NULL)),
    CHECK ((scan_status = 'PENDING') = (object_version IS NULL)),
    CHECK (scan_status <> 'AVAILABLE' OR sha256 IS NOT NULL)
);
SELECT file_service.enable_tenant_rls('file_service.file_store');
CREATE INDEX file_store_entity_idx ON file_service.file_store (tenant_id, owner_module, entity_type, entity_id);
