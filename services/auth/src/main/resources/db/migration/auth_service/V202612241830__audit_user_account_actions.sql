ALTER TABLE audit_log DROP CONSTRAINT ck_audit_log__entity_type;
ALTER TABLE audit_log ADD CONSTRAINT ck_audit_log__entity_type
    CHECK (entity_type IN ('IDENTITY_SETTING', 'IDENTITY_PROVIDER', 'USER_ACCOUNT'));

COMMENT ON TABLE audit_log IS 'Append-only change audit of tenant identity settings, providers and user account actions; never holds secrets.';
