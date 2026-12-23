CREATE TABLE process_checkpoint (
    id uuid CONSTRAINT pk_process_checkpoint PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    definition_version_id uuid NOT NULL,
    completions_json jsonb NOT NULL DEFAULT '[]',
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_process_checkpoint__completions CHECK (jsonb_typeof(completions_json) = 'array'),
    CONSTRAINT ck_process_checkpoint__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
COMMENT ON TABLE process_checkpoint IS 'Versioned process progress and its immutable definition version.';
COMMENT ON COLUMN process_checkpoint.completions_json IS 'Ordered step completions and condition results for replay.';
SELECT enable_tenant_rls('process_checkpoint');
SELECT install_row_audit_guard('process_checkpoint');
