-- PAT-101: registration cards and slips issued per patient; every reprint is numbered and carries
-- a reason. Append-only: an issued document is never changed or removed.
CREATE TABLE patient_printed_document (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    document_type varchar(30) NOT NULL,
    document_id uuid NOT NULL,
    reprint_no integer NOT NULL,
    reason_code varchar(30),
    reason_text varchar(200),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_printed_document PRIMARY KEY (id),
    CONSTRAINT fk_patient_printed_document__patient FOREIGN KEY (tenant_id, patient_id)
        REFERENCES patient_master (tenant_id, id),
    CONSTRAINT ck_patient_printed_document__document_type
        CHECK (document_type IN ('PATIENT_CARD', 'PATIENT_REG_SLIP')),
    CONSTRAINT ck_patient_printed_document__reason_code
        CHECK (reason_code IS NULL OR reason_code IN ('LOST', 'DAMAGED', 'DETAILS_CHANGED', 'OTHER')),
    CONSTRAINT ck_patient_printed_document__reprint_reason CHECK (
        (reprint_no = 0 AND reason_code IS NULL AND reason_text IS NULL)
        OR (reprint_no > 0 AND reason_code IS NOT NULL
            AND (reason_code <> 'OTHER' OR (reason_text IS NOT NULL AND length(btrim(reason_text)) > 0)))
    ),
    CONSTRAINT ck_patient_printed_document__deleted_consistency
        CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
COMMENT ON TABLE patient_printed_document IS 'Registration cards and slips issued per patient, with numbered reprints (PAT-101).';
SELECT enable_tenant_rls('patient_printed_document');
SELECT install_row_audit_guard('patient_printed_document');
CREATE UNIQUE INDEX uk_patient_printed_document__reprint
    ON patient_printed_document (tenant_id, patient_id, document_type, reprint_no);
CREATE INDEX ix_patient_printed_document__patient
    ON patient_printed_document (tenant_id, patient_id, created_at DESC);
