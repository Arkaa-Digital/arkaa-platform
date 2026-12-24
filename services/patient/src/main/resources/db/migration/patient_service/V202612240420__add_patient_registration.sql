-- CORE-037: manual registration. UHIDs come from a per-facility series provisioned by an administrator;
-- the application role may only read and advance it (config/provision-service-schemas.sql).
CREATE TABLE patient_uhid_series (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    prefix varchar(8) NOT NULL,
    next_value bigint NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_uhid_series PRIMARY KEY (id),
    CONSTRAINT uk_patient_uhid_series__tenant_facility UNIQUE (tenant_id, facility_id),
    -- UHIDs are unique per tenant, so two facilities never share a prefix.
    CONSTRAINT uk_patient_uhid_series__tenant_prefix UNIQUE (tenant_id, prefix),
    CONSTRAINT ck_patient_uhid_series__prefix CHECK (prefix ~ '^[A-Z][A-Z0-9]{0,7}$'),
    CONSTRAINT ck_patient_uhid_series__next_value CHECK (next_value BETWEEN 1 AND 100000000),
    CONSTRAINT ck_patient_uhid_series__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
COMMENT ON TABLE patient_uhid_series IS 'Gap-free UHID series per facility; advanced only in the registration transaction.';
SELECT enable_tenant_rls('patient_uhid_series');
SELECT install_row_audit_guard('patient_uhid_series');

-- Possible duplicates found at registration, kept for later review; never shown to the registrar.
CREATE TABLE patient_duplicate_candidate (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    candidate_patient_id uuid NOT NULL,
    score smallint NOT NULL,
    status varchar(10) NOT NULL DEFAULT 'OPEN',
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_duplicate_candidate PRIMARY KEY (id),
    CONSTRAINT uk_patient_duplicate_candidate__pair UNIQUE (tenant_id, patient_id, candidate_patient_id),
    CONSTRAINT fk_patient_duplicate_candidate__patient
        FOREIGN KEY (tenant_id, patient_id) REFERENCES patient_master (tenant_id, id),
    CONSTRAINT fk_patient_duplicate_candidate__candidate
        FOREIGN KEY (tenant_id, candidate_patient_id) REFERENCES patient_master (tenant_id, id),
    CONSTRAINT ck_patient_duplicate_candidate__score CHECK (score BETWEEN 0 AND 200),
    CONSTRAINT ck_patient_duplicate_candidate__status CHECK (status IN ('OPEN', 'DISMISSED', 'MERGED')),
    CONSTRAINT ck_patient_duplicate_candidate__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE INDEX ix_patient_duplicate_candidate__candidate ON patient_duplicate_candidate (tenant_id, candidate_patient_id);
COMMENT ON TABLE patient_duplicate_candidate IS 'Suspected duplicates recorded at registration for later review.';
SELECT enable_tenant_rls('patient_duplicate_candidate');
SELECT install_row_audit_guard('patient_duplicate_candidate');

-- One registration per request key and registrar; a repeated request returns the same patient.
CREATE UNIQUE INDEX uk_patient_access__register ON patient_access (tenant_id, facility_id, created_by, request_id)
    WHERE operation = 'REGISTER';
