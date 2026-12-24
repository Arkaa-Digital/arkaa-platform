CREATE TABLE audit_log (
    id uuid CONSTRAINT pk_audit_log PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    entity_type varchar(40) NOT NULL
        CONSTRAINT ck_audit_log__entity_type CHECK (entity_type IN ('IDENTITY_SETTING', 'IDENTITY_PROVIDER')),
    entity_id uuid,
    action varchar(40) NOT NULL
        CONSTRAINT ck_audit_log__action CHECK (action ~ '^[A-Z][A-Z_]{1,39}$'),
    before_value jsonb,
    after_value jsonb,
    CONSTRAINT ck_audit_log__change CHECK (before_value IS NOT NULL OR after_value IS NOT NULL)
);

CREATE INDEX ix_audit_log__tenant_id_created_at ON audit_log (tenant_id, created_at);

ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_log FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_audit_log__tenant_isolation ON audit_log
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE FUNCTION reject_audit_mutation() RETURNS trigger
LANGUAGE plpgsql SET timezone = 'UTC' AS $$
BEGIN
    RAISE EXCEPTION 'Audit records are immutable';
END;
$$;

CREATE TRIGGER audit_log_immutable BEFORE UPDATE OR DELETE ON audit_log
FOR EACH ROW EXECUTE FUNCTION reject_audit_mutation();
CREATE TRIGGER audit_log_no_truncate BEFORE TRUNCATE ON audit_log
FOR EACH STATEMENT EXECUTE FUNCTION reject_audit_mutation();

COMMENT ON TABLE audit_log IS 'Append-only change audit of tenant identity settings and providers; written in the same transaction as each change; never holds secrets.';
