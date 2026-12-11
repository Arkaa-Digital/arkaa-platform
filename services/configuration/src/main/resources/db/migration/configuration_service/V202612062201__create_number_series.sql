CREATE TABLE number_series_master (
    id uuid CONSTRAINT pk_number_series_master PRIMARY KEY,
    tenant_id uuid NOT NULL,
    series_code varchar(30) NOT NULL,
    facility_id uuid,
    pattern varchar(60) NOT NULL,
    next_value bigint NOT NULL DEFAULT 1 CONSTRAINT ck_number_series_master__next_value CHECK (next_value > 0),
    reset_rule varchar(20) NOT NULL
      CONSTRAINT ck_number_series_master__reset_rule CHECK (reset_rule IN ('NEVER','YEARLY','FINANCIAL_YEAR','MONTHLY','DAILY')),
    current_period varchar(10) NOT NULL DEFAULT '',
    gap_free boolean NOT NULL DEFAULT false,
    gst_registration varchar(15) CONSTRAINT uk_number_series_master__gst_registration UNIQUE CONSTRAINT ck_number_series_master__gst_registration CHECK (gst_registration ~ '^[0-9A-Z]{15}$'),
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT ck_number_series_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT uk_number_series_master__tenant_id_id_series_code UNIQUE (tenant_id, id, series_code),
    CONSTRAINT uk_number_series_master__tenant_id_gst_registration UNIQUE (tenant_id, gst_registration),
    CONSTRAINT uk_number_series_master__scope UNIQUE NULLS NOT DISTINCT (tenant_id, facility_id, series_code, gst_registration),
    CONSTRAINT ck_number_series_master__invoice_registration CHECK ((series_code = 'INVOICE') = (gst_registration IS NOT NULL)),
    CONSTRAINT ck_number_series_master__invoice_rules CHECK (series_code <> 'INVOICE' OR (facility_id IS NULL AND reset_rule = 'FINANCIAL_YEAR' AND gap_free))
);

CREATE TABLE facility_billing_registration (
    id uuid CONSTRAINT pk_facility_billing_registration PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    gst_registration varchar(15) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT ck_facility_billing_registration__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT uk_facility_billing_registration__tenant_id_facility_id UNIQUE (tenant_id, facility_id),
    CONSTRAINT fk_facility_billing_registration__number_series_master FOREIGN KEY (tenant_id, gst_registration)
      REFERENCES number_series_master (tenant_id, gst_registration)
);

CREATE TABLE number_allocation (
    id uuid CONSTRAINT pk_number_allocation PRIMARY KEY,
    tenant_id uuid NOT NULL,
    series_id uuid NOT NULL,
    facility_id uuid,
    series_code varchar(30) NOT NULL,
    period varchar(10) NOT NULL,
    allocated_value varchar(40) NOT NULL,
    entity_type varchar(40) NOT NULL,
    entity_id uuid NOT NULL,
    status varchar(10) NOT NULL DEFAULT 'USED' CONSTRAINT ck_number_allocation__status CHECK (status IN ('USED','VOIDED')),
    void_reason varchar(200),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT ck_number_allocation__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT fk_number_allocation__number_series_master FOREIGN KEY (tenant_id, series_id, series_code)
      REFERENCES number_series_master (tenant_id, id, series_code),
    CONSTRAINT uk_number_allocation__series_id_allocated_value UNIQUE (series_id, allocated_value),
    CONSTRAINT uk_number_allocation__tenant_id_series_code_entity_id UNIQUE (tenant_id, series_code, entity_id),
    CONSTRAINT ck_number_allocation__void_reason CHECK ((status = 'VOIDED') = (void_reason IS NOT NULL))
);
COMMENT ON TABLE number_series_master IS 'Numbering rules and the current counter for each tenant series.';
COMMENT ON TABLE facility_billing_registration IS 'Billing registration used to resolve the invoice series for a facility.';
COMMENT ON TABLE number_allocation IS 'Allocated document numbers and cancellation history.';
COMMENT ON COLUMN number_allocation.facility_id IS 'Facility that initiated the allocation, when supplied.';

SELECT enable_tenant_rls('number_series_master');
SELECT enable_tenant_rls('facility_billing_registration');
SELECT enable_tenant_rls('number_allocation');

SELECT install_row_audit_guard('number_series_master');
SELECT install_row_audit_guard('facility_billing_registration');
SELECT install_row_audit_guard('number_allocation');
