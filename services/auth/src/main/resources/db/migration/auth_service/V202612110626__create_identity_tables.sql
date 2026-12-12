CREATE TABLE user_master (
    id uuid CONSTRAINT pk_user_master PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_user_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    identity_subject uuid NOT NULL,
    enabled boolean NOT NULL DEFAULT false,
    CONSTRAINT uk_user_master__tenant_identity UNIQUE (tenant_id, identity_subject),
    CONSTRAINT uk_user_master__tenant_id UNIQUE (tenant_id, id)
);

ALTER TABLE user_master ENABLE ROW LEVEL SECURITY;
ALTER TABLE user_master FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_user_master__tenant_isolation ON user_master
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE user_master IS 'Local staff identity and upstream account state.';
SELECT install_row_audit_guard('user_master');

CREATE TABLE role_master (
    id uuid CONSTRAINT pk_role_master PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_role_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    code varchar(80) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    CONSTRAINT uk_role_master__tenant_code UNIQUE (tenant_id, code),
    CONSTRAINT uk_role_master__tenant_id UNIQUE (tenant_id, id)
);

ALTER TABLE role_master ENABLE ROW LEVEL SECURITY;
ALTER TABLE role_master FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_role_master__tenant_isolation ON role_master
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE role_master IS 'Tenant role definitions.';
SELECT install_row_audit_guard('role_master');

CREATE TABLE permission_master (
    id uuid CONSTRAINT pk_permission_master PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_permission_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    code varchar(120) NOT NULL,
    CONSTRAINT ck_permission_master__tenant_code CHECK (code ~ '^[A-Z][A-Z0-9_]*[.][A-Z][A-Z0-9_]*[.][A-Z][A-Z0-9_]*$' AND code NOT LIKE 'SA.%'),
    CONSTRAINT uk_permission_master__tenant_code UNIQUE (tenant_id, code),
    CONSTRAINT uk_permission_master__tenant_id UNIQUE (tenant_id, id)
);

ALTER TABLE permission_master ENABLE ROW LEVEL SECURITY;
ALTER TABLE permission_master FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_permission_master__tenant_isolation ON permission_master
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE permission_master IS 'Permission codes registered for a tenant.';
SELECT install_row_audit_guard('permission_master');

CREATE TABLE role_permission_map (
    id uuid CONSTRAINT pk_role_permission_map PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_role_permission_map__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    role_id uuid NOT NULL,
    permission_id uuid NOT NULL,
    CONSTRAINT fk_role_permission_map__role FOREIGN KEY (tenant_id, role_id) REFERENCES role_master (tenant_id, id),
    CONSTRAINT fk_role_permission_map__permission FOREIGN KEY (tenant_id, permission_id) REFERENCES permission_master (tenant_id, id),
    CONSTRAINT uk_role_permission_map__assignment UNIQUE (tenant_id, role_id, permission_id)
);

ALTER TABLE role_permission_map ENABLE ROW LEVEL SECURITY;
ALTER TABLE role_permission_map FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_role_permission_map__tenant_isolation ON role_permission_map
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE role_permission_map IS 'Permissions assigned to a tenant role.';
SELECT install_row_audit_guard('role_permission_map');

CREATE TABLE user_role_map (
    id uuid CONSTRAINT pk_user_role_map PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_user_role_map__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    user_id uuid NOT NULL,
    role_id uuid NOT NULL,
    active boolean NOT NULL DEFAULT true,
    CONSTRAINT fk_user_role_map__user FOREIGN KEY (tenant_id, user_id) REFERENCES user_master (tenant_id, id),
    CONSTRAINT fk_user_role_map__role FOREIGN KEY (tenant_id, role_id) REFERENCES role_master (tenant_id, id),
    CONSTRAINT uk_user_role_map__assignment UNIQUE (tenant_id, user_id, facility_id, role_id)
);

ALTER TABLE user_role_map ENABLE ROW LEVEL SECURITY;
ALTER TABLE user_role_map FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_user_role_map__tenant_isolation ON user_role_map
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE user_role_map IS 'Roles assigned to local staff in a facility.';
SELECT install_row_audit_guard('user_role_map');

COMMENT ON COLUMN user_master.identity_subject IS 'Stable subject of the verified upstream identity.';

CREATE INDEX ix_role_permission_map__permission ON role_permission_map (tenant_id, permission_id);

CREATE INDEX ix_user_role_map__role ON user_role_map (tenant_id, role_id);

CREATE INDEX ix_user_master__active_subject ON user_master (tenant_id, identity_subject)
    WHERE enabled AND deleted_at IS NULL;
