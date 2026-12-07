CREATE TABLE workflow_definition (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    def_code varchar(60) NOT NULL,
    next_version integer NOT NULL DEFAULT 2 CONSTRAINT ck_workflow_definition__next_version CHECK (next_version >= 2),
    published_version integer,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT pk_workflow_definition PRIMARY KEY (id),
    CONSTRAINT ck_workflow_definition__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT uk_workflow_definition__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT uk_workflow_definition__tenant_id_def_code UNIQUE (tenant_id, def_code)
);

CREATE TABLE workflow_version (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    definition_id uuid NOT NULL,
    version_no integer NOT NULL CONSTRAINT ck_workflow_version__version_no CHECK (version_no > 0),
    definition_doc jsonb NOT NULL,
    upload_key varchar(128) NOT NULL,
    schema_version varchar(10) NOT NULL DEFAULT '1',
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT pk_workflow_version PRIMARY KEY (id),
    CONSTRAINT ck_workflow_version__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT fk_workflow_version__workflow_definition FOREIGN KEY (tenant_id, definition_id) REFERENCES workflow_definition (tenant_id, id),
    CONSTRAINT uk_workflow_version__tenant_id_upload_key UNIQUE (tenant_id, upload_key),
    CONSTRAINT uk_workflow_version__tenant_id_definition_id_version_no UNIQUE (tenant_id, definition_id, version_no)
);

CREATE TABLE connector_allowlist (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    connector_code varchar(60) NOT NULL,
    step_kind varchar(20) NOT NULL CONSTRAINT ck_connector_allowlist__step_kind CHECK (step_kind IN ('source','lookup','write','dump-file')),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT pk_connector_allowlist PRIMARY KEY (id),
    CONSTRAINT ck_connector_allowlist__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT uk_connector_allowlist__tenant_id_connector_code_step_kind UNIQUE (tenant_id, connector_code, step_kind)
);

COMMENT ON TABLE workflow_definition IS 'Tenant pipeline identifiers and publication pointers.';
COMMENT ON TABLE workflow_version IS 'Immutable versions of tenant pipeline definitions.';
COMMENT ON TABLE connector_allowlist IS 'Tenant connector and step combinations permitted in pipeline definitions.';
COMMENT ON COLUMN workflow_definition.next_version IS 'Next version number reserved by an upload.';
COMMENT ON COLUMN workflow_version.upload_key IS 'Request identifier for an idempotent upload.';

SELECT enable_tenant_rls('workflow_definition');
ALTER POLICY tenant_isolation ON workflow_definition RENAME TO rls_workflow_definition__tenant_isolation;

SELECT enable_tenant_rls('workflow_version');
ALTER POLICY tenant_isolation ON workflow_version RENAME TO rls_workflow_version__tenant_isolation;

SELECT enable_tenant_rls('connector_allowlist');
ALTER POLICY tenant_isolation ON connector_allowlist RENAME TO rls_connector_allowlist__tenant_isolation;
