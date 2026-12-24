-- CFG-101: bills of supply and credit notes get their own gap-free series per GST registration,
-- next to the invoice series. Every GST series needs the invoice series of the same registration
-- in the same tenant, and one registration has at most one series per code across tenants.
ALTER TABLE number_series_master
    ADD COLUMN invoice_series_code varchar(30)
        GENERATED ALWAYS AS (CASE WHEN gst_registration IS NOT NULL THEN 'INVOICE' END) STORED;
ALTER TABLE number_series_master
    ADD CONSTRAINT uk_number_series_master__gst_registration_series_code
        UNIQUE (gst_registration, series_code);
ALTER TABLE number_series_master
    ADD CONSTRAINT uk_number_series_master__tenant_id_gst_registration_series_code
        UNIQUE (tenant_id, gst_registration, series_code);

ALTER TABLE facility_billing_registration
    ADD COLUMN invoice_series_code varchar(30) GENERATED ALWAYS AS ('INVOICE') STORED;
ALTER TABLE facility_billing_registration
    DROP CONSTRAINT fk_facility_billing_registration__number_series_master;
ALTER TABLE facility_billing_registration
    ADD CONSTRAINT fk_facility_billing_registration__number_series_master
        FOREIGN KEY (tenant_id, gst_registration, invoice_series_code)
        REFERENCES number_series_master (tenant_id, gst_registration, series_code);

ALTER TABLE number_series_master
    ADD CONSTRAINT fk_number_series_master__number_series_master
        FOREIGN KEY (tenant_id, gst_registration, invoice_series_code)
        REFERENCES number_series_master (tenant_id, gst_registration, series_code);

ALTER TABLE number_series_master
    DROP CONSTRAINT ck_number_series_master__invoice_registration,
    DROP CONSTRAINT ck_number_series_master__invoice_rules,
    DROP CONSTRAINT uk_number_series_master__gst_registration,
    DROP CONSTRAINT uk_number_series_master__tenant_id_gst_registration;
ALTER TABLE number_series_master
    ADD CONSTRAINT ck_number_series_master__gst_registration_series
        CHECK ((series_code IN ('INVOICE','BILL_OF_SUPPLY','CREDIT_NOTE')) = (gst_registration IS NOT NULL)),
    ADD CONSTRAINT ck_number_series_master__gst_series_rules
        CHECK (series_code NOT IN ('INVOICE','BILL_OF_SUPPLY','CREDIT_NOTE')
               OR (facility_id IS NULL AND reset_rule = 'FINANCIAL_YEAR' AND gap_free));

COMMENT ON COLUMN number_series_master.invoice_series_code IS
    'INVOICE when the series belongs to a GST registration; ties it to that registration''s invoice series.';
