-- Patients this service may reference; filled from patient events (CORE-019), never by the app role.
CREATE TABLE patient_reference (
    id uuid CONSTRAINT pk_patient_reference PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    status varchar(12) NOT NULL CONSTRAINT ck_patient_reference__status
        CHECK (status IN ('ACTIVE','INACTIVE','DECEASED','MERGED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_patient_reference__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_patient_reference__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE TABLE care_episode (
    id uuid CONSTRAINT pk_care_episode PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    episode_type varchar(20) NOT NULL CONSTRAINT ck_care_episode__type
        CHECK (episode_type IN ('PREGNANCY','DIALYSIS','CHEMOTHERAPY','PHYSIOTHERAPY','OTHER')),
    status varchar(10) NOT NULL DEFAULT 'OPEN' CONSTRAINT ck_care_episode__status
        CHECK (status IN ('OPEN','CLOSED')),
    opened_at timestamptz NOT NULL,
    closed_at timestamptz,
    request_key uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_care_episode__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT uk_care_episode__tenant_id_request_key UNIQUE (tenant_id, request_key),
    CONSTRAINT fk_care_episode__patient_reference
        FOREIGN KEY (tenant_id, patient_id) REFERENCES patient_reference (tenant_id, id),
    CONSTRAINT ck_care_episode__closed CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL)),
    CONSTRAINT ck_care_episode__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE INDEX ix_care_episode__tenant_id_patient_id ON care_episode (tenant_id, patient_id);

CREATE TABLE encounter (
    id uuid CONSTRAINT pk_encounter PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    encounter_type varchar(10) NOT NULL CONSTRAINT ck_encounter__type
        CHECK (encounter_type IN ('OP','IP','ER','DAYCARE','TELE','HOME')),
    department_id uuid NOT NULL,
    attending_practitioner_id uuid,
    payer_class varchar(12) NOT NULL CONSTRAINT ck_encounter__payer_class
        CHECK (payer_class IN ('CASH','INSURANCE','CORPORATE','SCHEME')),
    status varchar(12) NOT NULL DEFAULT 'IN_PROGRESS' CONSTRAINT ck_encounter__status
        CHECK (status IN ('PLANNED','ARRIVED','IN_PROGRESS','COMPLETED','CANCELLED')),
    parent_encounter_id uuid,
    care_episode_id uuid,
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    request_key uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_encounter__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT uk_encounter__tenant_id_request_key UNIQUE (tenant_id, request_key),
    CONSTRAINT fk_encounter__patient_reference
        FOREIGN KEY (tenant_id, patient_id) REFERENCES patient_reference (tenant_id, id),
    CONSTRAINT fk_encounter__encounter
        FOREIGN KEY (tenant_id, parent_encounter_id) REFERENCES encounter (tenant_id, id),
    CONSTRAINT fk_encounter__care_episode
        FOREIGN KEY (tenant_id, care_episode_id) REFERENCES care_episode (tenant_id, id),
    CONSTRAINT ck_encounter__finished
        CHECK ((status IN ('COMPLETED','CANCELLED')) = (finished_at IS NOT NULL)),
    CONSTRAINT ck_encounter__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
-- BR-ENC-02: one open IP encounter per patient.
CREATE UNIQUE INDEX ix_encounter__tenant_patient_open_ip
    ON encounter (tenant_id, patient_id)
    WHERE encounter_type = 'IP' AND status NOT IN ('COMPLETED','CANCELLED') AND deleted_at IS NULL;
CREATE INDEX ix_encounter__tenant_id_patient_id ON encounter (tenant_id, patient_id);

SELECT enable_tenant_rls('patient_reference');
SELECT enable_tenant_rls('care_episode');
SELECT enable_tenant_rls('encounter');
SELECT install_row_audit_guard('patient_reference');
SELECT install_row_audit_guard('care_episode');
SELECT install_row_audit_guard('encounter');
COMMENT ON TABLE patient_reference IS 'Patients known from patient events; read-only for the application role.';
COMMENT ON TABLE care_episode IS 'Care episode grouping encounters of a long treatment.';
COMMENT ON TABLE encounter IS 'Any contact of a patient with the facility; shared key for clinical and billing records.';
