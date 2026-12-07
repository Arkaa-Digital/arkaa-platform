CREATE TABLE outbox_event (
    tenant_id uuid NOT NULL,
    event_id uuid NOT NULL,
    sequence_id bigint GENERATED ALWAYS AS IDENTITY,
    facility_id uuid NOT NULL,
    subject text NOT NULL,
    payload jsonb NOT NULL,
    published_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT pk_outbox_event PRIMARY KEY (tenant_id, event_id)
);
CREATE INDEX ix_outbox_event__tenant_id_sequence_id__pending ON outbox_event (tenant_id, sequence_id) WHERE published_at IS NULL;
SELECT enable_tenant_rls('outbox_event');

CREATE TABLE processed_event (
    tenant_id uuid NOT NULL,
    consumer text NOT NULL,
    event_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT pk_processed_event PRIMARY KEY (tenant_id, consumer, event_id)
);
SELECT enable_tenant_rls('processed_event');

COMMENT ON TABLE outbox_event IS 'Tenant events pending publication and their delivery state.';
COMMENT ON TABLE processed_event IS 'Per-consumer event reception markers for duplicate suppression.';
