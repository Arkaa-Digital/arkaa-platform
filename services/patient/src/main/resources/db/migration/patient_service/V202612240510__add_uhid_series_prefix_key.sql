-- UHIDs are unique per tenant, so two facilities of a tenant never share a UHID series prefix.
ALTER TABLE patient_uhid_series
    ADD CONSTRAINT uk_patient_uhid_series__tenant_prefix UNIQUE (tenant_id, prefix);
