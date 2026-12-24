-- PAT-101 decision Q1: an uploaded Aadhaar document is kept as the file only; its number, even
-- encrypted, is never stored. Numbers already stored are removed, then the rule is enforced.
-- The update runs in this migration's transaction with row security lifted for the owner only for
-- that statement, so rows of every tenant are cleared; it is forced again before the commit.
ALTER TABLE patient_document NO FORCE ROW LEVEL SECURITY;
UPDATE patient_document
SET document_number = NULL, document_number_key_version = NULL
WHERE document_type = 'AADHAAR' AND document_number IS NOT NULL;
ALTER TABLE patient_document FORCE ROW LEVEL SECURITY;
ALTER TABLE patient_document ADD CONSTRAINT ck_patient_document__no_aadhaar_number
    CHECK (document_type <> 'AADHAAR' OR (document_number IS NULL AND document_number_key_version IS NULL));
