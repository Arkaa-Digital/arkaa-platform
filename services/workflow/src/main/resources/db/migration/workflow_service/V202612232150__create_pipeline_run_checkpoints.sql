ALTER TABLE workflow_version
    ADD CONSTRAINT uk_workflow_version__tenant_id_id UNIQUE (tenant_id, id);

CREATE TABLE pipeline_run (
    id uuid CONSTRAINT pk_pipeline_run PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    workflow_version_id uuid NOT NULL,
    request_key uuid NOT NULL,
    status varchar(12) NOT NULL DEFAULT 'PENDING' CONSTRAINT ck_pipeline_run__status
        CHECK (status IN ('PENDING', 'RUNNING', 'FAILED', 'COMPLETED')),
    next_step integer NOT NULL DEFAULT 0 CONSTRAINT ck_pipeline_run__next_step CHECK (next_step BETWEEN 0 AND 32),
    checkpoint_bytes bytea,
    lease_id uuid,
    lease_expires_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_pipeline_run__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT uk_pipeline_run__tenant_facility_actor_request
        UNIQUE (tenant_id, facility_id, actor_id, request_key),
    CONSTRAINT fk_pipeline_run__workflow_version
        FOREIGN KEY (tenant_id, workflow_version_id) REFERENCES workflow_version (tenant_id, id),
    CONSTRAINT ck_pipeline_run__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT ck_pipeline_run__lease_consistency CHECK (
        (status = 'RUNNING' AND lease_id IS NOT NULL AND lease_expires_at IS NOT NULL)
        OR (status <> 'RUNNING' AND lease_id IS NULL AND lease_expires_at IS NULL)),
    CONSTRAINT ck_pipeline_run__checkpoint_size CHECK (octet_length(checkpoint_bytes) <= 1048604)
);
CREATE INDEX ix_pipeline_run__tenant_id_workflow_version_id
    ON pipeline_run (tenant_id, workflow_version_id);

CREATE TABLE pipeline_run_step (
    id uuid CONSTRAINT pk_pipeline_run_step PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    run_id uuid NOT NULL,
    ordinal integer NOT NULL CONSTRAINT ck_pipeline_run_step__ordinal CHECK (ordinal BETWEEN 0 AND 31),
    status varchar(12) NOT NULL CONSTRAINT ck_pipeline_run_step__status CHECK (status IN ('FAILED', 'COMPLETED')),
    failure_code varchar(32),
    file_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_pipeline_run_step__tenant_id_run_id_ordinal UNIQUE (tenant_id, run_id, ordinal),
    CONSTRAINT fk_pipeline_run_step__pipeline_run
        FOREIGN KEY (tenant_id, run_id) REFERENCES pipeline_run (tenant_id, id),
    CONSTRAINT ck_pipeline_run_step__failure_code CHECK (
        (status = 'FAILED' AND failure_code IN ('step-failed', 'definition-invalid') AND failure_code IS NOT NULL
         AND file_id IS NULL)
        OR (status = 'COMPLETED' AND failure_code IS NULL)),
    CONSTRAINT ck_pipeline_run_step__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

SELECT enable_tenant_rls('pipeline_run');
SELECT enable_tenant_rls('pipeline_run_step');
SELECT install_row_audit_guard('pipeline_run');
SELECT install_row_audit_guard('pipeline_run_step');
COMMENT ON TABLE pipeline_run IS 'A tenant execution pinned to an immutable workflow version.';
COMMENT ON TABLE pipeline_run_step IS 'Sanitised step outcomes and file references for a pipeline run.';
COMMENT ON COLUMN pipeline_run.checkpoint_bytes IS 'Authenticated encrypted rows at the last completed boundary, cleared after completion.';
