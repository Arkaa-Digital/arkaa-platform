-- PAT-101: an issue is deduplicated on the caller's Idempotency-Key; a repeated key never prints,
-- records or announces a document again.
ALTER TABLE patient_printed_document ADD COLUMN request_id uuid;
COMMENT ON COLUMN patient_printed_document.request_id IS 'Idempotency-Key of the issuing request (PAT-101).';
CREATE UNIQUE INDEX uk_patient_printed_document__request
    ON patient_printed_document (tenant_id, created_by, request_id)
    WHERE request_id IS NOT NULL;
