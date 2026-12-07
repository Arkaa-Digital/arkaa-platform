CREATE TABLE workflow_definition (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    def_code varchar(60) NOT NULL,
    next_version integer NOT NULL DEFAULT 2 CHECK (next_version >= 2),
    published_version integer,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version integer NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, id),
    UNIQUE (tenant_id, def_code)
);

CREATE TABLE workflow_version (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    definition_id uuid NOT NULL,
    version_no integer NOT NULL CHECK (version_no > 0),
    definition_doc jsonb NOT NULL,
    upload_key varchar(128) NOT NULL,
    schema_version varchar(10) NOT NULL DEFAULT '1',
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version integer NOT NULL DEFAULT 0,
    FOREIGN KEY (tenant_id, definition_id) REFERENCES workflow_definition (tenant_id, id),
    UNIQUE (tenant_id, upload_key),
    UNIQUE (tenant_id, definition_id, version_no)
);

SELECT enable_tenant_rls('workflow_definition');
SELECT enable_tenant_rls('workflow_version');

CREATE TABLE connector_allowlist (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    connector_code varchar(60) NOT NULL,
    step_kind varchar(20) NOT NULL CHECK (step_kind IN ('source','lookup','write','dump-file')),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version integer NOT NULL DEFAULT 0,
    UNIQUE (tenant_id, connector_code, step_kind)
);
SELECT enable_tenant_rls('connector_allowlist');
