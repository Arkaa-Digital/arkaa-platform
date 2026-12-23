-- PRC-101: link a practitioner to a sign-in user (set by an administrator) and audit link changes and searches.
ALTER TABLE practitioner_master ADD COLUMN user_id uuid;
CREATE UNIQUE INDEX ix_practitioner_master__tenant_user
    ON practitioner_master (tenant_id, user_id)
    WHERE user_id IS NOT NULL AND deleted_at IS NULL;
COMMENT ON COLUMN practitioner_master.user_id IS 'Sign-in user linked by an administrator; one practitioner per user per tenant.';

CREATE TABLE practitioner_access_audit (
    id uuid CONSTRAINT pk_practitioner_access_audit PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    action varchar(16) NOT NULL CONSTRAINT ck_practitioner_access_audit__action
        CHECK (action IN ('SEARCH','LINK_USER','UNLINK_USER')),
    practitioner_id uuid,
    previous_user_id uuid,
    new_user_id uuid,
    reason varchar(200),
    result_count integer CONSTRAINT ck_practitioner_access_audit__result_count CHECK (result_count IS NULL OR result_count >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_practitioner_access_audit__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT ck_practitioner_access_audit__link_reason CHECK (
        action = 'SEARCH' OR (practitioner_id IS NOT NULL AND reason IS NOT NULL AND length(btrim(reason)) >= 5))
);
CREATE INDEX ix_practitioner_access_audit__tenant_created ON practitioner_access_audit (tenant_id, created_at);
SELECT enable_tenant_rls('practitioner_access_audit');
SELECT install_row_audit_guard('practitioner_access_audit');
COMMENT ON TABLE practitioner_access_audit IS 'Append-only record of practitioner searches and user link changes.';
