CREATE TABLE config_key_master (
    id uuid PRIMARY KEY,
    config_key varchar(100) NOT NULL UNIQUE,
    module_code varchar(10) NOT NULL,
    data_type varchar(10) NOT NULL CHECK (data_type IN ('STRING', 'INT', 'DECIMAL', 'BOOL', 'ENUM', 'JSON')),
    allowed_values jsonb,
    default_value jsonb NOT NULL,
    scope_levels text[] NOT NULL CHECK (scope_levels <@ ARRAY['TENANT', 'FACILITY', 'DEPARTMENT']),
    description varchar(300) NOT NULL,
    is_sensitive boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version integer NOT NULL DEFAULT 0
);

CREATE TABLE config_value (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid,
    config_key varchar(100) NOT NULL REFERENCES config_key_master (config_key),
    scope_level varchar(20) NOT NULL CHECK (scope_level IN ('TENANT', 'FACILITY', 'DEPARTMENT')),
    scope_id uuid,
    value jsonb NOT NULL,
    effective_from timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version integer NOT NULL DEFAULT 0,
    CHECK ((scope_level = 'TENANT') = (scope_id IS NULL)),
    UNIQUE NULLS NOT DISTINCT (config_key, tenant_id, scope_level, scope_id, effective_from)
);

CREATE TABLE custom_field_master (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid,
    entity_type varchar(40) NOT NULL,
    field_key varchar(60) NOT NULL CHECK (field_key ~ '^[a-z][a-z0-9]*(_[a-z0-9]+)*$'),
    label varchar(100) NOT NULL,
    data_type varchar(20) NOT NULL CHECK (data_type IN ('TEXT', 'NUMBER', 'DATE', 'BOOL', 'DROPDOWN', 'MULTI_SELECT')),
    options_indicator_code varchar(20),
    validation jsonb,
    required_rule varchar(500),
    screen_placement jsonb NOT NULL,
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version integer NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    UNIQUE (tenant_id, entity_type, field_key)
);

SELECT enable_tenant_rls('config_value');
SELECT enable_tenant_rls('custom_field_master');
