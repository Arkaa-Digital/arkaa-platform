-- CORE-049: a refused user export id is recorded in the account audit (export id and request
-- facility only, no rows).
ALTER TABLE audit_log DROP CONSTRAINT ck_audit_log__entity_type;
ALTER TABLE audit_log ADD CONSTRAINT ck_audit_log__entity_type
    CHECK (entity_type IN ('IDENTITY_SETTING', 'IDENTITY_PROVIDER', 'USER_ACCOUNT', 'USER_EXPORT'));

COMMENT ON TABLE audit_log IS 'Append-only change audit of tenant identity settings, providers, user account actions and refused user exports; never holds secrets.';
