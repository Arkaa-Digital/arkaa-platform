-- CORE-044: one-time event republish runs, claimed once per tenant so they never repeat.
CREATE TABLE organisation_service.event_backfill (
    id uuid CONSTRAINT pk_event_backfill PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    name varchar(60) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_event_backfill__tenant_id_name UNIQUE (tenant_id, name),
    CONSTRAINT ck_event_backfill__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
SELECT enable_tenant_rls('organisation_service.event_backfill');

COMMENT ON TABLE organisation_service.event_backfill IS 'One-time event republish runs per tenant (CORE-044).';
