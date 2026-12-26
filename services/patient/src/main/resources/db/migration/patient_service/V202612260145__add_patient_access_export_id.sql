-- CORE-049: a list page served for an export records the export id with the patient ids returned.
ALTER TABLE patient_access ADD COLUMN export_id uuid;
COMMENT ON COLUMN patient_access.export_id IS 'Export the page was served for (CORE-049); ids only, no row data.';
CREATE INDEX ix_patient_access__export ON patient_access (tenant_id, export_id) WHERE export_id IS NOT NULL;
