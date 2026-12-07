CREATE TABLE config_key_master (
    id uuid CONSTRAINT pk_config_key_master PRIMARY KEY,
    tenant_id uuid NOT NULL CONSTRAINT ck_config_key_master__platform_tenant
        CHECK (tenant_id = '00000000-0000-0000-0000-000000000001'::uuid),
    is_shared boolean NOT NULL,
    config_key varchar(100) NOT NULL CONSTRAINT uk_config_key_master__config_key UNIQUE,
    module_code varchar(10) NOT NULL,
    data_type varchar(10) NOT NULL CONSTRAINT ck_config_key_master__data_type CHECK (data_type IN ('STRING', 'INT', 'DECIMAL', 'BOOL', 'ENUM', 'JSON')),
    allowed_values jsonb,
    default_value jsonb NOT NULL,
    scope_levels text[] NOT NULL CONSTRAINT ck_config_key_master__scope_levels CHECK (scope_levels <@ ARRAY['TENANT', 'FACILITY', 'DEPARTMENT']),
    description varchar(300) NOT NULL,
    is_sensitive boolean NOT NULL DEFAULT false,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_config_key_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE TABLE config_value (
    id uuid CONSTRAINT pk_config_value PRIMARY KEY,
    tenant_id uuid NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid,
    config_key varchar(100) NOT NULL CONSTRAINT fk_config_value__config_key_master REFERENCES config_key_master (config_key),
    scope_level varchar(20) NOT NULL CONSTRAINT ck_config_value__scope_level CHECK (scope_level IN ('TENANT', 'FACILITY', 'DEPARTMENT')),
    scope_id uuid,
    value jsonb NOT NULL,
    effective_from timestamptz NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_config_value__scope_id CHECK ((scope_level = 'TENANT') = (scope_id IS NULL)),
    CONSTRAINT uk_config_value__scope_effective_from UNIQUE NULLS NOT DISTINCT (config_key, tenant_id, scope_level, scope_id, effective_from),
    CONSTRAINT ck_config_value__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE TABLE custom_field_master (
    id uuid CONSTRAINT pk_custom_field_master PRIMARY KEY,
    tenant_id uuid NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid,
    entity_type varchar(40) NOT NULL,
    field_key varchar(60) NOT NULL CONSTRAINT ck_custom_field_master__field_key CHECK (field_key ~ '^[a-z][a-z0-9]*(_[a-z0-9]+)*$'),
    label varchar(100) NOT NULL,
    data_type varchar(20) NOT NULL CONSTRAINT ck_custom_field_master__data_type CHECK (data_type IN ('TEXT', 'NUMBER', 'DATE', 'BOOL', 'DROPDOWN', 'MULTI_SELECT')),
    options_indicator_code varchar(20),
    validation jsonb,
    required_rule varchar(500),
    screen_placement jsonb NOT NULL,
    is_active boolean NOT NULL DEFAULT true,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_custom_field_master__tenant_id_entity_type_field_key UNIQUE (tenant_id, entity_type, field_key),
    CONSTRAINT ck_custom_field_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

SELECT enable_tenant_rls('config_value');
SELECT enable_tenant_rls('custom_field_master');

ALTER TABLE config_key_master ENABLE ROW LEVEL SECURITY;
ALTER TABLE config_key_master FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_config_key_master__operations ON config_key_master TO CURRENT_USER
    USING (true) WITH CHECK (true);
CREATE POLICY rls_config_key_master__tenant_isolation ON config_key_master FOR SELECT
    USING (is_shared AND nullif(current_setting('app.tenant_id', true), '') IS NOT NULL);

COMMENT ON TABLE config_key_master IS 'Platform settings keys and their default values.';
COMMENT ON TABLE config_value IS 'Effective dated settings overrides by tenant and scope.';
COMMENT ON TABLE custom_field_master IS 'Tenant-defined fields for supported record types.';

SELECT install_row_audit_guard('config_key_master');
SELECT install_row_audit_guard('config_value');
SELECT install_row_audit_guard('custom_field_master');
