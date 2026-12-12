CREATE TABLE practitioner_master (
    id uuid CONSTRAINT pk_practitioner_master PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    practitioner_type varchar(20) NOT NULL CONSTRAINT ck_practitioner_master__type
        CHECK (practitioner_type IN ('DOCTOR','NURSE','TECHNICIAN','PHARMACIST','DIETITIAN','PHYSIO','COUNSELLOR','OTHER')),
    full_name varchar(150) NOT NULL CONSTRAINT ck_practitioner_master__name CHECK (btrim(full_name) <> ''),
    mobile varchar(15) NOT NULL CONSTRAINT ck_practitioner_master__mobile CHECK (btrim(mobile) <> ''),
    engagement_type varchar(20) NOT NULL CONSTRAINT ck_practitioner_master__engagement
        CHECK (engagement_type IN ('EMPLOYED','VISITING','CONSULTANT','RESIDENT','INTERN')),
    council_name varchar(80),
    registration_no varchar(40),
    registration_valid_to date,
    status varchar(24) NOT NULL DEFAULT 'PENDING_CREDENTIALING' CONSTRAINT ck_practitioner_master__status
        CHECK (status IN ('PENDING_CREDENTIALING','ACTIVE','INACTIVE')),
    request_key uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_practitioner_master__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT uk_practitioner_master__tenant_id_request_key UNIQUE (tenant_id, request_key),
    CONSTRAINT ck_practitioner_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT ck_practitioner_master__registration_pair CHECK ((council_name IS NULL) = (registration_no IS NULL)),
    CONSTRAINT ck_practitioner_master__registration_required CHECK (
        practitioner_type NOT IN ('DOCTOR','PHARMACIST')
        OR (council_name IS NOT NULL AND btrim(council_name) <> ''
            AND registration_no IS NOT NULL AND btrim(registration_no) <> ''))
);

CREATE UNIQUE INDEX ix_practitioner_master__tenant_council_registration
    ON practitioner_master (tenant_id, lower(council_name), lower(registration_no))
    WHERE registration_no IS NOT NULL;

CREATE TABLE practitioner_facility_map (
    id uuid CONSTRAINT pk_practitioner_facility_map PRIMARY KEY,
    tenant_id uuid NOT NULL,
    practitioner_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    department_id uuid NOT NULL,
    is_primary boolean NOT NULL,
    can_admit boolean NOT NULL,
    can_operate boolean NOT NULL,
    privileges jsonb,
    valid_from date NOT NULL,
    valid_to date,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT fk_practitioner_facility_map__practitioner_master
        FOREIGN KEY (tenant_id, practitioner_id) REFERENCES practitioner_master (tenant_id, id),
    CONSTRAINT ck_practitioner_facility_map__validity CHECK (valid_to >= valid_from),
    CONSTRAINT ck_practitioner_facility_map__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE UNIQUE INDEX ix_practitioner_facility_map__tenant_practitioner_location
    ON practitioner_facility_map (tenant_id, practitioner_id, facility_id, department_id)
    WHERE deleted_at IS NULL;
CREATE INDEX ix_practitioner_facility_map__tenant_id_practitioner_id
    ON practitioner_facility_map (tenant_id, practitioner_id);

SELECT enable_tenant_rls('practitioner_master');
SELECT enable_tenant_rls('practitioner_facility_map');
SELECT install_row_audit_guard('practitioner_master');
SELECT install_row_audit_guard('practitioner_facility_map');
COMMENT ON TABLE practitioner_master IS 'Tenant practitioner profiles and council registration details.';
COMMENT ON TABLE practitioner_facility_map IS 'Facility and department assignments for credentialed practitioners.';
