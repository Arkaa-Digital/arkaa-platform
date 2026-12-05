CREATE TABLE audited_sample (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    created_at timestamptz NOT NULL,
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL,
    updated_by uuid NOT NULL,
    version bigint NOT NULL,
    name text NOT NULL
);
SELECT enable_tenant_rls('audited_sample');
