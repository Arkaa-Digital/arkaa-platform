-- CORE-049: a list page served for an export records the export id with the record ids returned.
CREATE TABLE organisation_service.organisation_access (
    id uuid CONSTRAINT pk_organisation_access PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    export_id uuid NOT NULL,
    entity_type varchar(40) NOT NULL,
    record_ids uuid[] NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_organisation_access__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
SELECT enable_tenant_rls('organisation_service.organisation_access');
CREATE INDEX ix_organisation_access__export ON organisation_service.organisation_access (tenant_id, export_id);

COMMENT ON TABLE organisation_service.organisation_access IS 'Export pages served (CORE-049): export id and record ids only, no row data.';
