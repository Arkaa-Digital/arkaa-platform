CREATE TABLE number_series_master (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    series_code varchar(30) NOT NULL,
    facility_id uuid,
    pattern varchar(60) NOT NULL,
    next_value bigint NOT NULL DEFAULT 1 CHECK (next_value > 0),
    reset_rule varchar(20) NOT NULL
      CHECK (reset_rule IN ('NEVER','YEARLY','FINANCIAL_YEAR','MONTHLY','DAILY')),
    current_period varchar(10) NOT NULL DEFAULT '',
    gap_free boolean NOT NULL DEFAULT false,
    gst_registration varchar(15) UNIQUE CHECK (gst_registration ~ '^[0-9A-Z]{15}$'),
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0,
    CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    UNIQUE (tenant_id, id, series_code),
    UNIQUE (tenant_id, gst_registration),
    UNIQUE NULLS NOT DISTINCT (tenant_id, facility_id, series_code, gst_registration),
    CHECK ((series_code = 'INVOICE') = (gst_registration IS NOT NULL)),
    CHECK (series_code <> 'INVOICE' OR (facility_id IS NULL AND reset_rule = 'FINANCIAL_YEAR' AND gap_free))
);

CREATE TABLE facility_billing_registration (
    id uuid PRIMARY KEY,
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
    CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    UNIQUE (tenant_id, facility_id),
    FOREIGN KEY (tenant_id, gst_registration)
      REFERENCES number_series_master (tenant_id, gst_registration)
);

CREATE TABLE number_allocation (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    series_id uuid NOT NULL,
    facility_id uuid,
    series_code varchar(30) NOT NULL,
    period varchar(10) NOT NULL,
    allocated_value varchar(40) NOT NULL,
    entity_type varchar(40) NOT NULL,
    entity_id uuid NOT NULL,
    status varchar(10) NOT NULL DEFAULT 'USED' CHECK (status IN ('USED','VOIDED')),
    void_reason varchar(200),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0,
    CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    FOREIGN KEY (tenant_id, series_id, series_code)
      REFERENCES number_series_master (tenant_id, id, series_code),
    UNIQUE (series_id, allocated_value),
    UNIQUE (tenant_id, series_code, entity_id),
    CHECK ((status = 'VOIDED') = (void_reason IS NOT NULL))
);
COMMENT ON TABLE number_series_master IS 'Numbering rules and the current counter for each tenant series.';
COMMENT ON TABLE facility_billing_registration IS 'Billing registration used to resolve the invoice series for a facility.';
COMMENT ON TABLE number_allocation IS 'Allocated document numbers and cancellation history.';
COMMENT ON COLUMN number_allocation.facility_id IS 'Facility that initiated the allocation, when supplied.';

SELECT enable_tenant_rls('number_series_master');
SELECT enable_tenant_rls('facility_billing_registration');
SELECT enable_tenant_rls('number_allocation');
