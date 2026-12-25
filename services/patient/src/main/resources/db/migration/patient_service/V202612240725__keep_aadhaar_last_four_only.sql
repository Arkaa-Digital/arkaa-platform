-- PAT-101 decision Q1: a hospital that is not an authorised requesting entity keeps only the last
-- four Aadhaar digits (masked) and the keyed lookup for the duplicate search; the full number,
-- even encrypted, is removed and can no longer be stored.
ALTER TABLE patient_master DROP CONSTRAINT ck_patient_master__aadhaar_protection;
ALTER TABLE patient_master DROP COLUMN aadhaar_number;
ALTER TABLE patient_master ADD CONSTRAINT ck_patient_master__aadhaar_protection CHECK (
    (aadhaar_blind_index IS NULL AND aadhaar_key_version IS NULL AND aadhaar_masked IS NULL)
    OR (aadhaar_blind_index IS NOT NULL AND octet_length(aadhaar_blind_index) = 32
        AND aadhaar_key_version IS NOT NULL AND aadhaar_masked IS NOT NULL)
);
