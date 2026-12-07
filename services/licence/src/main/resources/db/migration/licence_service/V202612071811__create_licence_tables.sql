CREATE TABLE module_master (
    id uuid CONSTRAINT pk_module_master PRIMARY KEY,
    tenant_id uuid NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001'
        CONSTRAINT ck_module_master__platform_tenant CHECK (tenant_id = '00000000-0000-0000-0000-000000000001'),
    facility_id uuid,
    module_code varchar(20) NOT NULL CONSTRAINT uk_module_master__module_code UNIQUE
        CONSTRAINT ck_module_master__code CHECK (module_code ~ '^[A-Z][A-Z0-9]{1,19}$'),
    required_module_codes varchar(20)[] NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_module_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE TABLE tenant_licence (
    id uuid CONSTRAINT pk_tenant_licence PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    module_id uuid NOT NULL CONSTRAINT fk_tenant_licence__module_master REFERENCES module_master (id),
    state varchar(10) NOT NULL CONSTRAINT ck_tenant_licence__state
        CHECK (state IN ('TRIAL', 'ACTIVE', 'GRACE', 'SUSPENDED', 'EXPIRED')),
    suspended_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_tenant_licence__suspended_at CHECK ((state = 'SUSPENDED') = (suspended_at IS NOT NULL)),
    CONSTRAINT ck_tenant_licence__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE UNIQUE INDEX ix_tenant_licence__tenant_id_module_id__current
    ON tenant_licence (tenant_id, module_id) WHERE deleted_at IS NULL;
CREATE INDEX ix_tenant_licence__module_id ON tenant_licence (module_id);

CREATE TABLE feature_flag (
    id uuid CONSTRAINT pk_feature_flag PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    module_id uuid NOT NULL CONSTRAINT fk_feature_flag__module_master REFERENCES module_master (id),
    flag_code varchar(80) NOT NULL,
    is_enabled boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_feature_flag__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE UNIQUE INDEX ix_feature_flag__tenant_id_module_id_flag_code__current
    ON feature_flag (tenant_id, module_id, flag_code) WHERE deleted_at IS NULL;
CREATE INDEX ix_feature_flag__module_id ON feature_flag (module_id);

ALTER TABLE module_master ENABLE ROW LEVEL SECURITY;
ALTER TABLE module_master FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_module_master__catalogue_owner ON module_master TO CURRENT_USER
    USING (true) WITH CHECK (true);
CREATE POLICY rls_module_master__tenant_isolation ON module_master FOR SELECT
    USING (deleted_at IS NULL AND nullif(current_setting('app.tenant_id', true), '')::uuid IS NOT NULL);

ALTER TABLE tenant_licence ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_licence FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_tenant_licence__tenant_isolation ON tenant_licence
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

ALTER TABLE feature_flag ENABLE ROW LEVEL SECURITY;
ALTER TABLE feature_flag FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_feature_flag__tenant_isolation ON feature_flag
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

COMMENT ON TABLE module_master IS 'Shared module codes and licence dependencies.';
COMMENT ON TABLE tenant_licence IS 'Module entitlement state and suspension time for each tenant.';
COMMENT ON TABLE feature_flag IS 'Tenant-specific feature settings scoped to a module.';

CREATE FUNCTION fn_guard_licence_row_audit() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.created_at IS DISTINCT FROM OLD.created_at OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
        RAISE EXCEPTION 'Creation metadata cannot be changed' USING ERRCODE = '23514';
    END IF;
    IF NEW.version IS NOT DISTINCT FROM OLD.version THEN
        NEW.version := OLD.version + 1;
    ELSIF NEW.version IS DISTINCT FROM OLD.version + 1 THEN
        RAISE EXCEPTION 'Row version must increase by one' USING ERRCODE = '23514';
    END IF;
    IF NEW.updated_at IS NOT DISTINCT FROM OLD.updated_at THEN
        NEW.updated_at := statement_timestamp();
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER tg_module_master__guard_audit BEFORE UPDATE ON module_master
    FOR EACH ROW EXECUTE FUNCTION fn_guard_licence_row_audit();
CREATE TRIGGER tg_tenant_licence__guard_audit BEFORE UPDATE ON tenant_licence
    FOR EACH ROW EXECUTE FUNCTION fn_guard_licence_row_audit();
CREATE TRIGGER tg_feature_flag__guard_audit BEFORE UPDATE ON feature_flag
    FOR EACH ROW EXECUTE FUNCTION fn_guard_licence_row_audit();
