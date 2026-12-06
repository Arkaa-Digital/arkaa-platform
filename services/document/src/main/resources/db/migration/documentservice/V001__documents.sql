CREATE TABLE documentservice.document_template_master (
    id uuid PRIMARY KEY, tenant_id uuid NOT NULL, facility_id uuid,
    template_code varchar(40) NOT NULL, module_code varchar(10) NOT NULL,
    language varchar(10) NOT NULL, paper_size varchar(20) NOT NULL CHECK
        (paper_size IN ('A4', 'A5', 'THERMAL_80', 'THERMAL_58', 'LABEL_50x25', 'WRISTBAND')),
    html_body text NOT NULL, css text, version_no integer NOT NULL CHECK (version_no > 0),
    is_default boolean NOT NULL, status varchar(20) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'RETIRED')),
    created_at timestamptz NOT NULL DEFAULT now(), created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(), updated_by uuid NOT NULL, version integer NOT NULL DEFAULT 0,
    deleted_at timestamptz, deleted_by uuid,
    UNIQUE NULLS NOT DISTINCT (tenant_id, template_code, language, facility_id, version_no),
    UNIQUE (tenant_id, id, version_no)
);
SELECT documentservice.enable_tenant_rls('documentservice.document_template_master');

CREATE TABLE documentservice.generated_document (
    id uuid PRIMARY KEY, tenant_id uuid NOT NULL, facility_id uuid NOT NULL,
    template_id uuid NOT NULL, template_version integer NOT NULL,
    entity_type varchar(40) NOT NULL, entity_id uuid NOT NULL, patient_id uuid, file_id uuid NOT NULL,
    data_hash varchar(64) NOT NULL, verification_code varchar(20) NOT NULL UNIQUE,
    document_type varchar(40) NOT NULL, document_number varchar(80) NOT NULL, hospital text NOT NULL,
    signature_type varchar(10) NOT NULL DEFAULT 'NONE' CHECK (signature_type IN ('NONE', 'IMAGE', 'DSC', 'ESIGN')),
    signed_by uuid, signed_at timestamptz,
    status varchar(20) NOT NULL DEFAULT 'GENERATED' CHECK (status IN ('GENERATED', 'SIGNED', 'SUPERSEDED', 'VOID')),
    created_at timestamptz NOT NULL DEFAULT now(), created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(), updated_by uuid NOT NULL, version integer NOT NULL DEFAULT 0,
    FOREIGN KEY (tenant_id, template_id, template_version)
        REFERENCES documentservice.document_template_master (tenant_id, id, version_no)
);
CREATE INDEX generated_document_template_idx ON documentservice.generated_document (tenant_id, template_id);
SELECT documentservice.enable_tenant_rls('documentservice.generated_document');

CREATE POLICY verify_by_code ON documentservice.generated_document FOR SELECT TO CURRENT_USER
    USING (verification_code = pg_catalog.current_setting('app.document_verification_code', true));

CREATE FUNCTION documentservice.verify_document(code text)
    RETURNS TABLE (status text, document_type varchar, document_number varchar, hospital text, issued_at timestamptz)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog
    SET app.document_verification_code = ''
AS $$
BEGIN
    IF code IS NULL OR code !~ '^[A-Za-z0-9_-]{20}$' THEN
        RETURN;
    END IF;
    PERFORM set_config('app.document_verification_code', code, true);
    RETURN QUERY
        SELECT CASE WHEN d.status = 'SUPERSEDED' THEN 'Superseded' ELSE 'Valid' END,
               d.document_type, d.document_number, d.hospital, d.created_at
        FROM documentservice.generated_document d
        WHERE d.verification_code = code AND d.status <> 'VOID';
END;
$$;
REVOKE ALL ON FUNCTION documentservice.verify_document(text) FROM PUBLIC;
