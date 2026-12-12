CREATE TABLE process_wait (
    id uuid CONSTRAINT pk_process_wait PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    run_id uuid NOT NULL,
    due_at timestamptz,
    event_type varchar(120),
    correlation_id uuid,
    resumed_at timestamptz,
    resumed_event_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_process_wait__condition CHECK (
        (due_at IS NOT NULL AND event_type IS NULL AND correlation_id IS NULL)
        OR (due_at IS NULL AND event_type IS NOT NULL AND length(event_type) > 0 AND correlation_id IS NOT NULL)
    ),
    CONSTRAINT ck_process_wait__resumed_event CHECK (
        (resumed_at IS NULL AND resumed_event_id IS NULL)
        OR (resumed_at IS NOT NULL AND ((event_type IS NULL) = (resumed_event_id IS NULL)))
    ),
    CONSTRAINT ck_process_wait__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

COMMENT ON TABLE process_wait IS 'Pending and completed waits for individual process step executions.';
COMMENT ON COLUMN process_wait.correlation_id IS 'Identifier matched against the incoming event within the facility.';
COMMENT ON COLUMN process_wait.resumed_event_id IS 'Delivery that completed the wait, when event-driven.';
CREATE INDEX ix_process_wait__timer ON process_wait (tenant_id, facility_id, due_at, id)
    WHERE due_at IS NOT NULL AND resumed_at IS NULL AND deleted_at IS NULL;
CREATE INDEX ix_process_wait__event ON process_wait (tenant_id, facility_id, event_type, correlation_id)
    WHERE event_type IS NOT NULL AND resumed_at IS NULL AND deleted_at IS NULL;

SELECT enable_tenant_rls('process_wait');
SELECT install_row_audit_guard('process_wait');
