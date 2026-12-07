CREATE TABLE document_service.document_template_master (
    id uuid NOT NULL, tenant_id uuid NOT NULL, facility_id uuid,
    template_code varchar(40) NOT NULL, module_code varchar(10) NOT NULL,
    language varchar(10) NOT NULL, paper_size varchar(20) NOT NULL CONSTRAINT ck_document_template_master__paper_size CHECK
        (paper_size IN ('A4', 'A5', 'THERMAL_80', 'THERMAL_58', 'LABEL_50x25', 'WRISTBAND')),
    html_body text NOT NULL, css text, version_no integer NOT NULL CONSTRAINT ck_document_template_master__version_no CHECK (version_no > 0),
    is_default boolean NOT NULL, status varchar(20) NOT NULL CONSTRAINT ck_document_template_master__status CHECK (status IN ('DRAFT', 'PUBLISHED', 'RETIRED')),
    created_at timestamptz NOT NULL DEFAULT now(), created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(), updated_by uuid NOT NULL, version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz, deleted_by uuid,
    CONSTRAINT pk_document_template_master PRIMARY KEY (id),
    CONSTRAINT ck_document_template_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT uk_document_template_master__template_version UNIQUE NULLS NOT DISTINCT (tenant_id, template_code, language, facility_id, version_no),
    CONSTRAINT uk_document_template_master__tenant_id_id_version_no UNIQUE (tenant_id, id, version_no)
);
SELECT document_service.enable_tenant_rls('document_service.document_template_master');
SELECT document_service.install_row_audit_guard('document_service.document_template_master');

CREATE TABLE document_service.generated_document (
    id uuid NOT NULL, tenant_id uuid NOT NULL, facility_id uuid NOT NULL,
    template_id uuid NOT NULL, template_version integer NOT NULL,
    entity_type varchar(40) NOT NULL, entity_id uuid NOT NULL, patient_id uuid, file_id uuid NOT NULL,
    data_hash varchar(64) NOT NULL, verification_code varchar(20) NOT NULL,
    document_type varchar(40) NOT NULL, document_number varchar(80) NOT NULL, hospital text NOT NULL,
    signature_type varchar(10) NOT NULL DEFAULT 'NONE' CONSTRAINT ck_generated_document__signature_type CHECK (signature_type IN ('NONE', 'IMAGE', 'DSC', 'ESIGN')),
    signed_by uuid, signed_at timestamptz,
    status varchar(20) NOT NULL DEFAULT 'GENERATED' CONSTRAINT ck_generated_document__status CHECK (status IN ('GENERATED', 'SIGNED', 'SUPERSEDED', 'VOID')),
    created_at timestamptz NOT NULL DEFAULT now(), created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(), updated_by uuid NOT NULL, version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz, deleted_by uuid,
    CONSTRAINT pk_generated_document PRIMARY KEY (id),
    CONSTRAINT ck_generated_document__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT uk_generated_document__verification_code UNIQUE (verification_code),
    CONSTRAINT fk_generated_document__document_template_master FOREIGN KEY (tenant_id, template_id, template_version)
        REFERENCES document_service.document_template_master (tenant_id, id, version_no)
);
CREATE INDEX ix_generated_document__tenant_id_template_id ON document_service.generated_document (tenant_id, template_id);
SELECT document_service.enable_tenant_rls('document_service.generated_document');
SELECT document_service.install_row_audit_guard('document_service.generated_document');

COMMENT ON TABLE document_service.document_template_master IS 'Tenant-owned versioned templates for rendered documents.';
COMMENT ON TABLE document_service.generated_document IS 'Document metadata and verification state for generated files.';
COMMENT ON COLUMN document_service.generated_document.data_hash IS 'Digest of the source snapshot used to render the file.';
COMMENT ON COLUMN document_service.generated_document.verification_code IS 'Opaque code for the public verification endpoint.';

CREATE POLICY rls_generated_document__verify_by_code ON document_service.generated_document FOR SELECT TO CURRENT_USER
    USING (verification_code = pg_catalog.current_setting('app.document_verification_code', true));

CREATE FUNCTION document_service.verify_document(code text)
    RETURNS TABLE (status text, document_type varchar, document_number varchar, hospital text, issued_at timestamptz)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog
AS $$
DECLARE
    previous_code text := current_setting('app.document_verification_code', true);
BEGIN
    IF code IS NULL OR code !~ '^[A-Za-z0-9_-]{20}$' THEN
        RETURN;
    END IF;
    PERFORM set_config('app.document_verification_code', code, true);
    RETURN QUERY
        SELECT CASE WHEN d.status = 'SUPERSEDED' THEN 'Superseded' ELSE 'Valid' END,
               d.document_type, d.document_number, d.hospital, d.created_at
        FROM document_service.generated_document d
        WHERE d.verification_code = code AND d.deleted_at IS NULL AND d.status <> 'VOID';
    PERFORM set_config('app.document_verification_code', coalesce(previous_code, ''), true);
END;
$$;
REVOKE ALL ON FUNCTION document_service.verify_document(text) FROM PUBLIC;
