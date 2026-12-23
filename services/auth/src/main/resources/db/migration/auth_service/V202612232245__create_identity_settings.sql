CREATE TABLE identity_setting (
    id uuid CONSTRAINT pk_identity_setting PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_identity_setting__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    sso_enabled boolean NOT NULL DEFAULT false,
    local_login_enabled boolean NOT NULL DEFAULT true,
    password_min_length integer NOT NULL DEFAULT 12
        CONSTRAINT ck_identity_setting__password_min_length CHECK (password_min_length BETWEEN 12 AND 128),
    password_require_uppercase boolean NOT NULL DEFAULT true
        CONSTRAINT ck_identity_setting__password_require_uppercase CHECK (password_require_uppercase),
    password_require_lowercase boolean NOT NULL DEFAULT true
        CONSTRAINT ck_identity_setting__password_require_lowercase CHECK (password_require_lowercase),
    password_require_digit boolean NOT NULL DEFAULT true
        CONSTRAINT ck_identity_setting__password_require_digit CHECK (password_require_digit),
    password_require_special boolean NOT NULL DEFAULT false,
    password_history_count integer NOT NULL DEFAULT 0
        CONSTRAINT ck_identity_setting__password_history_count CHECK (password_history_count BETWEEN 0 AND 24),
    password_max_age_days integer NOT NULL DEFAULT 0
        CONSTRAINT ck_identity_setting__password_max_age_days CHECK (password_max_age_days BETWEEN 0 AND 3650),
    password_lockout_threshold integer NOT NULL DEFAULT 5
        CONSTRAINT ck_identity_setting__password_lockout_threshold CHECK (password_lockout_threshold BETWEEN 1 AND 5),
    session_idle_timeout_minutes integer NOT NULL DEFAULT 30
        CONSTRAINT ck_identity_setting__session_idle_timeout CHECK (session_idle_timeout_minutes BETWEEN 5 AND 480),
    CONSTRAINT uk_identity_setting__tenant UNIQUE (tenant_id)
);

ALTER TABLE identity_setting ENABLE ROW LEVEL SECURITY;
ALTER TABLE identity_setting FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_identity_setting__tenant_isolation ON identity_setting
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE identity_setting IS 'Tenant sign-in settings; absent rows mean the platform defaults (local login on, single sign-on off).';
SELECT install_row_audit_guard('identity_setting');

CREATE TABLE identity_provider (
    id uuid CONSTRAINT pk_identity_provider PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_identity_provider__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    display_name varchar(80) NOT NULL,
    provider_type varchar(8) NOT NULL
        CONSTRAINT ck_identity_provider__type CHECK (provider_type IN ('OIDC', 'SAML')),
    issuer varchar(2048) NOT NULL,
    client_id varchar(255) NOT NULL,
    allowed_domains text[] NOT NULL DEFAULT '{}',
    auto_create_users boolean NOT NULL DEFAULT false,
    default_role varchar(80),
    enabled boolean NOT NULL DEFAULT false,
    tested boolean NOT NULL DEFAULT false,
    CONSTRAINT uk_identity_provider__tenant_id UNIQUE (tenant_id, id)
);

CREATE UNIQUE INDEX uk_identity_provider__tenant_display_name
    ON identity_provider (tenant_id, lower(display_name)) WHERE deleted_at IS NULL;

ALTER TABLE identity_provider ENABLE ROW LEVEL SECURITY;
ALTER TABLE identity_provider FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_identity_provider__tenant_isolation ON identity_provider
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE identity_provider IS 'Tenant single sign-on providers; holds no secret, so rows may be listed and audited.';
SELECT install_row_audit_guard('identity_provider');

-- Client secrets live apart from provider rows, encrypted by the service before insert, and
-- are never selected by any read path of the API.
CREATE TABLE identity_provider_secret (
    id uuid CONSTRAINT pk_identity_provider_secret PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_identity_provider_secret__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    provider_id uuid NOT NULL,
    secret_ciphertext bytea NOT NULL,
    key_reference varchar(120) NOT NULL,
    CONSTRAINT uk_identity_provider_secret__tenant_provider UNIQUE (tenant_id, provider_id),
    CONSTRAINT fk_identity_provider_secret__provider
        FOREIGN KEY (tenant_id, provider_id) REFERENCES identity_provider (tenant_id, id) ON DELETE CASCADE
);

ALTER TABLE identity_provider_secret ENABLE ROW LEVEL SECURITY;
ALTER TABLE identity_provider_secret FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_identity_provider_secret__tenant_isolation ON identity_provider_secret
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE identity_provider_secret IS 'Encrypted client secrets of single sign-on providers; write and delete only.';
SELECT install_row_audit_guard('identity_provider_secret');
