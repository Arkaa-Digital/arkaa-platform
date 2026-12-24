CREATE TABLE patient_master (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    uhid varchar(20) NOT NULL,
    title_code smallint,
    first_name varchar(100) NOT NULL,
    middle_name varchar(100),
    last_name varchar(100),
    date_of_birth date,
    age_years smallint,
    age_months smallint,
    age_days smallint,
    dob_is_estimated boolean NOT NULL DEFAULT false,
    gender varchar(10) NOT NULL,
    marital_status varchar(12),
    relation_type varchar(10),
    relation_name varchar(150),
    primary_mobile varchar(10) NOT NULL,
    secondary_mobile varchar(10),
    email varchar(200),
    guardian_name varchar(150),
    guardian_relation varchar(40),
    guardian_mobile varchar(10),
    present_house_no varchar(120),
    present_street varchar(120),
    present_area varchar(120),
    present_village varchar(120),
    present_taluk varchar(120),
    present_district varchar(120),
    present_state varchar(60),
    present_pincode varchar(6),
    present_country varchar(60),
    permanent_same_as_present boolean NOT NULL DEFAULT true,
    permanent_house_no varchar(120),
    permanent_street varchar(120),
    permanent_area varchar(120),
    permanent_village varchar(120),
    permanent_taluk varchar(120),
    permanent_district varchar(120),
    permanent_state varchar(60),
    permanent_pincode varchar(6),
    permanent_country varchar(60),
    aadhaar_number bytea,
    passport_number bytea,
    pan_number bytea,
    blood_group varchar(12),
    mother_tongue varchar(40),
    nationality varchar(40),
    religion varchar(40),
    caste_category varchar(10),
    occupation varchar(80),
    employer_name varchar(150),
    corporate_id varchar(40),
    employee_id varchar(40),
    is_vip boolean NOT NULL DEFAULT false,
    is_mlc boolean NOT NULL DEFAULT false,
    is_emergency boolean NOT NULL DEFAULT false,
    allergies text,
    medical_history text,
    photo_file_id uuid,
    abha_number varchar(17),
    abha_address varchar(100),
    abha_verified_at timestamptz,
    preferred_language varchar(10),
    is_unknown boolean NOT NULL DEFAULT false,
    registered_facility_id uuid NOT NULL,
    registration_source varchar(15) NOT NULL,
    merged_into_patient_id uuid,
    deceased_at timestamptz,
    search_text tsvector GENERATED ALWAYS AS (to_tsvector('simple'::regconfig, first_name || ' ' || coalesce(middle_name, '') || ' ' || coalesce(last_name, '') || ' ' || uhid || ' ' || primary_mobile)) STORED,
    status varchar(10) NOT NULL,
    ext jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    facility_id uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_master PRIMARY KEY (id),
    CONSTRAINT ck_patient_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT ck_patient_master__gender CHECK (gender IN ('MALE', 'FEMALE', 'OTHER')),
    CONSTRAINT ck_patient_master__marital_status CHECK (marital_status IN ('SINGLE', 'MARRIED', 'DIVORCED', 'WIDOWED', 'SEPARATED')),
    CONSTRAINT ck_patient_master__caste_category CHECK (caste_category IN ('GENERAL', 'OBC', 'SC', 'ST', 'OTHER')),
    CONSTRAINT ck_patient_master__registration_source CHECK (registration_source IN ('COUNTER', 'SCAN_SHARE', 'KIOSK', 'PORTAL', 'ER', 'LAB_WALKIN', 'CAMP', 'IMPORT')),
    aadhaar_blind_index bytea,
    aadhaar_key_version varchar(40),
    aadhaar_masked varchar(30),
    CONSTRAINT ck_patient_master__aadhaar_protection CHECK (
        (aadhaar_number IS NULL AND aadhaar_blind_index IS NULL AND aadhaar_key_version IS NULL AND aadhaar_masked IS NULL)
        OR (aadhaar_number IS NOT NULL AND aadhaar_blind_index IS NOT NULL AND octet_length(aadhaar_blind_index) = 32
            AND aadhaar_key_version IS NOT NULL AND aadhaar_masked IS NOT NULL)
    ),
    pan_blind_index bytea,
    pan_key_version varchar(40),
    pan_masked varchar(30),
    CONSTRAINT ck_patient_master__pan_protection CHECK (
        (pan_number IS NULL AND pan_blind_index IS NULL AND pan_key_version IS NULL AND pan_masked IS NULL)
        OR (pan_number IS NOT NULL AND pan_blind_index IS NOT NULL AND octet_length(pan_blind_index) = 32
            AND pan_key_version IS NOT NULL AND pan_masked IS NOT NULL)
    ),
    passport_blind_index bytea,
    passport_key_version varchar(40),
    passport_masked varchar(30),
    CONSTRAINT ck_patient_master__passport_protection CHECK (
        (passport_number IS NULL AND passport_blind_index IS NULL AND passport_key_version IS NULL AND passport_masked IS NULL)
        OR (passport_number IS NOT NULL AND passport_blind_index IS NOT NULL AND octet_length(passport_blind_index) = 32
            AND passport_key_version IS NOT NULL AND passport_masked IS NOT NULL)
    ),
    CONSTRAINT uk_patient_master__tenant_patient UNIQUE (tenant_id, id),
    CONSTRAINT uk_patient_master__tenant_uhid UNIQUE (tenant_id, uhid),
    CONSTRAINT fk_patient_master__merged_patient FOREIGN KEY (tenant_id, merged_into_patient_id) REFERENCES patient_master (tenant_id, id),
    CONSTRAINT ck_patient_master__registered_facility CHECK (facility_id = registered_facility_id),
    CONSTRAINT ck_patient_master__status CHECK (status IN ('ACTIVE', 'INACTIVE', 'DECEASED', 'MERGED')),
    CONSTRAINT ck_patient_master__primary_mobile CHECK (primary_mobile ~ '^[0-9]{10}$'),
    CONSTRAINT ck_patient_master__age CHECK ((age_years IS NULL OR age_years BETWEEN 0 AND 150) AND
        (age_months IS NULL OR age_months BETWEEN 0 AND 11) AND (age_days IS NULL OR age_days BETWEEN 0 AND 30)),
    CONSTRAINT ck_patient_master__birth_or_age CHECK (date_of_birth IS NOT NULL OR age_years IS NOT NULL)
);

COMMENT ON TABLE patient_master IS 'Tenant patient identity and registration demographics.';
SELECT enable_tenant_rls('patient_master');
SELECT install_row_audit_guard('patient_master');

CREATE TABLE patient_relation (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    relation_type varchar(10) NOT NULL,
    relation_name varchar(150) NOT NULL,
    relation_mobile varchar(10),
    is_primary boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    facility_id uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_relation PRIMARY KEY (id),
    CONSTRAINT ck_patient_relation__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT fk_patient_relation__patient FOREIGN KEY (tenant_id, patient_id) REFERENCES patient_master (tenant_id, id)
);

COMMENT ON TABLE patient_relation IS 'Contact relationships recorded during patient registration.';
SELECT enable_tenant_rls('patient_relation');
SELECT install_row_audit_guard('patient_relation');

CREATE TABLE patient_flag (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    flag_type varchar(20) NOT NULL,
    notes varchar(300),
    is_active boolean NOT NULL DEFAULT true,
    source_module varchar(10) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    facility_id uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_flag PRIMARY KEY (id),
    CONSTRAINT ck_patient_flag__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT ck_patient_flag__flag_type CHECK (flag_type IN ('VIP', 'MLC', 'EMERGENCY', 'ALLERGY_ALERT', 'INFECTION_CONTROL', 'FALL_RISK', 'DNR', 'FINANCIAL_HOLD')),
    CONSTRAINT fk_patient_flag__patient FOREIGN KEY (tenant_id, patient_id) REFERENCES patient_master (tenant_id, id)
);

COMMENT ON TABLE patient_flag IS 'Flags associated with a patient.';
SELECT enable_tenant_rls('patient_flag');
SELECT install_row_audit_guard('patient_flag');

CREATE TABLE patient_document (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    document_name varchar(150) NOT NULL,
    document_type varchar(20) NOT NULL,
    document_number bytea,
    document_number_key_version varchar(40),
    file_id uuid NOT NULL,
    file_name varchar(200) NOT NULL,
    file_size int NOT NULL,
    mime_type varchar(60) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    facility_id uuid NOT NULL,
    CONSTRAINT pk_patient_document PRIMARY KEY (id),
    CONSTRAINT ck_patient_document__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT ck_patient_document__document_type CHECK (document_type IN ('AADHAAR', 'PASSPORT', 'PAN', 'DRIVING_LICENSE', 'VOTER_ID', 'INSURANCE_CARD', 'EMPLOYEE_ID', 'MLC_DOCUMENT', 'OTHER')),
    CONSTRAINT fk_patient_document__patient FOREIGN KEY (tenant_id, patient_id) REFERENCES patient_master (tenant_id, id),
    CONSTRAINT ck_patient_document__number_protection CHECK ((document_number IS NULL) = (document_number_key_version IS NULL)),
    CONSTRAINT ck_patient_document__file_size CHECK (file_size BETWEEN 1 AND 2097152),
    CONSTRAINT ck_patient_document__mime_type CHECK (mime_type IN ('application/pdf', 'image/jpeg', 'image/png'))
);

COMMENT ON TABLE patient_document IS 'Supporting documents and protected document identifiers.';
SELECT enable_tenant_rls('patient_document');
SELECT install_row_audit_guard('patient_document');

CREATE TABLE patient_registration (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    registration_number varchar(30) NOT NULL,
    registration_date timestamptz NOT NULL,
    registration_fee numeric(19,4) NOT NULL,
    discount_percent numeric(5,2),
    discount_amount numeric(19,4),
    discount_reason varchar(200),
    net_amount numeric(19,4) NOT NULL,
    payment_mode varchar(10) NOT NULL,
    approved_by_id uuid NOT NULL,
    receipt_id uuid,
    create_visit boolean NOT NULL DEFAULT false,
    consultation_type varchar(15),
    department_id uuid,
    doctor_id uuid,
    priority varchar(10),
    op_visit_id uuid,
    status varchar(10) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT pk_patient_registration PRIMARY KEY (id),
    CONSTRAINT ck_patient_registration__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT ck_patient_registration__priority CHECK (priority IN ('NORMAL', 'SENIOR', 'URGENT', 'VIP')),
    CONSTRAINT fk_patient_registration__patient FOREIGN KEY (tenant_id, patient_id) REFERENCES patient_master (tenant_id, id),
    CONSTRAINT uk_patient_registration__tenant_number UNIQUE (tenant_id, registration_number),
    CONSTRAINT ck_patient_registration__amounts CHECK (registration_fee >= 0 AND net_amount >= 0 AND discount_amount >= 0 AND discount_percent BETWEEN 0 AND 100),
    CONSTRAINT ck_patient_registration__visit_department CHECK (NOT create_visit OR department_id IS NOT NULL)
);

COMMENT ON TABLE patient_registration IS 'Registration, payment and initial consultation references.';
SELECT enable_tenant_rls('patient_registration');
SELECT install_row_audit_guard('patient_registration');

CREATE INDEX ix_patient_master__aadhaar_blind_lookup ON patient_master (tenant_id, facility_id, aadhaar_blind_index)
    WHERE deleted_at IS NULL AND aadhaar_blind_index IS NOT NULL;

CREATE INDEX ix_patient_master__pan_blind_lookup ON patient_master (tenant_id, facility_id, pan_blind_index)
    WHERE deleted_at IS NULL AND pan_blind_index IS NOT NULL;

CREATE INDEX ix_patient_master__passport_blind_lookup ON patient_master (tenant_id, facility_id, passport_blind_index)
    WHERE deleted_at IS NULL AND passport_blind_index IS NOT NULL;

CREATE INDEX ix_patient_master__mobile_lookup ON patient_master (tenant_id, facility_id, primary_mobile) WHERE deleted_at IS NULL;

CREATE INDEX ix_patient_master__registration_page ON patient_master (tenant_id, facility_id, created_at DESC, id DESC) WHERE deleted_at IS NULL;

CREATE INDEX gx_patient_master__search_text ON patient_master USING gin (search_text) WHERE deleted_at IS NULL;

COMMENT ON COLUMN patient_document.document_number IS 'Encrypted document identifier, when supplied.';

CREATE INDEX ix_patient_relation__patient ON patient_relation (tenant_id, patient_id) WHERE deleted_at IS NULL;

CREATE INDEX ix_patient_flag__patient ON patient_flag (tenant_id, patient_id) WHERE deleted_at IS NULL;

CREATE INDEX ix_patient_document__patient ON patient_document (tenant_id, patient_id) WHERE deleted_at IS NULL;

CREATE INDEX ix_patient_registration__patient ON patient_registration (tenant_id, patient_id) WHERE deleted_at IS NULL;
