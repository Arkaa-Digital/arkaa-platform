CREATE VIEW visible_patient WITH (security_invoker=true, security_barrier=true) AS
SELECT p.id, p.tenant_id, p.facility_id, p.created_at, p.status, p.gender, p.blood_group,
       p.is_emergency, p.date_of_birth, p.age_years, p.primary_mobile, p.uhid, p.search_text,
       p.aadhaar_blind_index, p.pan_blind_index, p.passport_blind_index,
       concat_ws(' ',p.first_name,p.middle_name,p.last_name) AS full_name
FROM patient_master p
WHERE p.disclosure_classification='STANDARD' AND NOT p.is_unknown AND p.deleted_at IS NULL
    AND NOT p.is_vip AND NOT p.is_mlc AND p.status IN ('ACTIVE','INACTIVE')
    AND NOT EXISTS (SELECT 1 FROM patient_flag f WHERE f.tenant_id=p.tenant_id
        AND f.patient_id=p.id AND f.is_active AND f.deleted_at IS NULL AND f.flag_type IN ('VIP','MLC'));

GRANT SELECT ON visible_patient TO patient_service_app;
CREATE TABLE patient_access (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    request_id uuid NOT NULL,
    operation varchar(40) NOT NULL,
    patient_ids uuid[] NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_access PRIMARY KEY (id),
    CONSTRAINT ck_patient_access__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
COMMENT ON TABLE patient_access IS 'Append-only disclosure and import audit for the current facility.';
SELECT enable_tenant_rls('patient_access');
SELECT install_row_audit_guard('patient_access');
CREATE UNIQUE INDEX uk_patient_access__import ON patient_access (tenant_id,facility_id,created_by,request_id)
    WHERE operation='IMPORT';

CREATE TABLE patient_import_allocation (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    request_id uuid NOT NULL,
    uhid varchar(20) NOT NULL,
    pipeline_actor uuid NOT NULL,
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_import_allocation PRIMARY KEY (id),
    CONSTRAINT uk_patient_import_allocation__request UNIQUE (tenant_id,facility_id,request_id),
    CONSTRAINT uk_patient_import_allocation__uhid UNIQUE (tenant_id,uhid),
    CONSTRAINT ck_patient_import_allocation__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
COMMENT ON TABLE patient_import_allocation IS 'Trusted facility number reservations for the import pipeline.';
SELECT enable_tenant_rls('patient_import_allocation');
SELECT install_row_audit_guard('patient_import_allocation');
