CREATE TABLE tenant_master (
    id uuid CONSTRAINT pk_tenant_master PRIMARY KEY,
    tenant_id uuid GENERATED ALWAYS AS (id) STORED NOT NULL,
    facility_id uuid,
    CONSTRAINT ck_tenant_master__reserved_id CHECK (id <> '00000000-0000-0000-0000-000000000001'::uuid),
    code varchar(30) NOT NULL CONSTRAINT uk_tenant_master__code UNIQUE,
    legal_name varchar(200) NOT NULL,
    display_name varchar(120) NOT NULL,
    slug varchar(50) NOT NULL CONSTRAINT uk_tenant_master__slug UNIQUE,
    tenant_type varchar(20) NOT NULL CONSTRAINT ck_tenant_master__tenant_type CHECK (tenant_type IN ('HOSPITAL','GROUP','CLINIC','LAB','PHARMACY')),
    country_code char(2) NOT NULL,
    currency_code char(3) NOT NULL,
    default_timezone varchar(40) NOT NULL,
    plan_tier varchar(20) NOT NULL CONSTRAINT ck_tenant_master__plan_tier CHECK (plan_tier IN ('STARTER','GROWTH','ENTERPRISE','NETWORK')),
    deployment_profile varchar(20) NOT NULL CONSTRAINT ck_tenant_master__deployment_profile CHECK (deployment_profile IN ('COMPACT','SAAS','DISTRIBUTED','EDGE')),
    data_region varchar(30) NOT NULL,
    contract_start date NOT NULL,
    contract_end date,
    primary_contact jsonb NOT NULL,
    billing_gstin varchar(15),
    status varchar(20) NOT NULL CONSTRAINT ck_tenant_master__status CHECK (status IN ('TRIAL','ACTIVE','SUSPENDED','CLOSED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_tenant_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
ALTER TABLE tenant_master ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_master FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_tenant_master__tenant_isolation ON tenant_master
  USING (id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (id = nullif(current_setting('app.tenant_id', true), '')::uuid);

CREATE TABLE facility_master (
    id uuid CONSTRAINT pk_facility_master PRIMARY KEY,
    tenant_id uuid NOT NULL CONSTRAINT fk_facility_master__tenant_master REFERENCES tenant_master (id),
    facility_id uuid GENERATED ALWAYS AS (id) STORED,
    code varchar(20) NOT NULL,
    name varchar(200) NOT NULL,
    facility_type varchar(20) NOT NULL CONSTRAINT ck_facility_master__facility_type CHECK (facility_type IN ('HOSPITAL','CLINIC','DAY_CARE','LAB','PHARMACY','DIAGNOSTIC')),
    hfr_id varchar(30),
    registration_no varchar(60),
    bed_capacity integer CONSTRAINT ck_facility_master__bed_capacity CHECK (bed_capacity >= 0),
    address jsonb NOT NULL,
    state_code varchar(5) NOT NULL,
    gstin varchar(15),
    phone varchar(15),
    email varchar(200),
    logo_file_id uuid,
    timezone varchar(40) NOT NULL,
    nabh_status varchar(20) CONSTRAINT ck_facility_master__nabh_status CHECK (nabh_status IN ('NONE','ENTRY_LEVEL','ACCREDITED')),
    status varchar(20) NOT NULL DEFAULT 'ACTIVE' CONSTRAINT ck_facility_master__status CHECK (status IN ('ACTIVE','INACTIVE')),
    inactive_from date CONSTRAINT ck_facility_master__inactive_from CHECK ((status = 'INACTIVE') = (inactive_from IS NOT NULL)),
    ext jsonb NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_facility_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    request_key varchar(128) NOT NULL,
    request_hash char(64) NOT NULL,
    CONSTRAINT uk_facility_master__tenant_id_code UNIQUE (tenant_id, code),
    CONSTRAINT uk_facility_master__tenant_id_request_key UNIQUE (tenant_id, request_key)
);
ALTER TABLE facility_master ENABLE ROW LEVEL SECURITY;
ALTER TABLE facility_master FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_facility_master__tenant_isolation ON facility_master
  USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
  WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);

COMMENT ON TABLE tenant_master IS 'Tenant profile and lifecycle record.';
COMMENT ON TABLE facility_master IS 'Tenant facilities with address and operational status.';

SELECT install_row_audit_guard('tenant_master');
SELECT install_row_audit_guard('facility_master');
