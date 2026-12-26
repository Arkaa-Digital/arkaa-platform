-- CORE-049: a user list page served for an export records the export id with the user ids
-- returned. Ids only, never names, e-mail addresses or other account data.
CREATE TABLE user_access (
    id uuid CONSTRAINT pk_user_access PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    export_id uuid NOT NULL,
    entity_type varchar(40) NOT NULL,
    record_ids uuid[] NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_user_access__entity_type CHECK (entity_type = 'USER'),
    CONSTRAINT ck_user_access__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

ALTER TABLE user_access ENABLE ROW LEVEL SECURITY;
ALTER TABLE user_access FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_user_access__tenant_isolation ON user_access
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
CREATE INDEX ix_user_access__export ON user_access (tenant_id, export_id);
COMMENT ON TABLE user_access IS 'User list pages served for an export (CORE-049): export id and user ids only.';
SELECT install_row_audit_guard('user_access');
