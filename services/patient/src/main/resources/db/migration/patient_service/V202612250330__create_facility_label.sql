-- Facility names printed on registration documents (PAT-101); filled from organisation facility
-- events, never edited by staff. Holds no personal data.
CREATE TABLE facility_label (
    id uuid CONSTRAINT pk_facility_label PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    code varchar(20) NOT NULL,
    name varchar(200) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    source_event_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_facility_label__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_facility_label__facility_id CHECK (facility_id = id),
    CONSTRAINT ck_facility_label__name CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_facility_label__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

ALTER TABLE facility_label ENABLE ROW LEVEL SECURITY;
ALTER TABLE facility_label FORCE ROW LEVEL SECURITY;
CREATE POLICY rls_facility_label__tenant_isolation ON facility_label
    USING (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
COMMENT ON TABLE facility_label IS 'Facility code and name printed on patient documents, from organisation events.';
SELECT install_row_audit_guard('facility_label');
