CREATE TABLE department_location (
    id uuid CONSTRAINT pk_department_location PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_department_location__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE INDEX ix_department_location__tenant_facility ON department_location(tenant_id, facility_id);
SELECT enable_tenant_rls('department_location');
SELECT install_row_audit_guard('department_location');
COMMENT ON TABLE department_location IS 'Trusted department_location records for practitioner assignment checks.';
CREATE TABLE credential_approval (
    id uuid CONSTRAINT pk_credential_approval PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    practitioner_id uuid NOT NULL,
    department_id uuid NOT NULL,
    can_admit boolean NOT NULL DEFAULT false,
    can_operate boolean NOT NULL DEFAULT false,
    valid_from date NOT NULL,
    valid_to date NOT NULL,
    approved boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_credential_approval__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE INDEX ix_credential_approval__tenant_facility ON credential_approval(tenant_id, facility_id);
SELECT enable_tenant_rls('credential_approval');
SELECT install_row_audit_guard('credential_approval');
ALTER TABLE practitioner_facility_map ADD COLUMN approval_id uuid NOT NULL;
COMMENT ON TABLE credential_approval IS 'Trusted credential_approval records for practitioner assignment checks.';
