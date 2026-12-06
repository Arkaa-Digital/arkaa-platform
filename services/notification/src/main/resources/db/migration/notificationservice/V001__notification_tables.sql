CREATE TABLE notification_template_master (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    template_code VARCHAR(40) NOT NULL,
    channel VARCHAR(10) NOT NULL CHECK (channel IN ('SMS', 'WHATSAPP', 'EMAIL', 'PUSH', 'IN_APP')),
    language VARCHAR(10) NOT NULL,
    subject VARCHAR(200) CHECK (subject IS NULL OR channel = 'EMAIL'),
    body TEXT NOT NULL,
    dlt_template_id VARCHAR(30) CHECK (channel <> 'SMS' OR dlt_template_id IS NOT NULL),
    wa_template_name VARCHAR(60),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID NOT NULL,
    version INT NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    deleted_by UUID,
    UNIQUE (tenant_id, template_code, channel, language)
);

CREATE TABLE notification_rule (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    trigger_event VARCHAR(80) NOT NULL,
    condition_cel VARCHAR(500),
    recipient_type VARCHAR(20) NOT NULL
        CHECK (recipient_type IN ('PATIENT', 'ATTENDANT', 'PRACTITIONER', 'ROLE', 'USER')),
    recipient_ref VARCHAR(80),
    channel_priority TEXT[] NOT NULL CHECK (
        cardinality(channel_priority) > 0
        AND channel_priority <@ ARRAY['SMS', 'WHATSAPP', 'EMAIL', 'PUSH', 'IN_APP']
    ),
    -- The code selects a template family. Channel and language identify a concrete variant.
    template_code VARCHAR(40) NOT NULL,
    quiet_hours JSONB,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID NOT NULL,
    version INT NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    deleted_by UUID,
    UNIQUE (tenant_id, id)
);

CREATE TABLE notification_log (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    facility_id UUID NOT NULL,
    rule_id UUID,
    channel VARCHAR(10) NOT NULL CHECK (channel IN ('SMS', 'WHATSAPP', 'EMAIL', 'PUSH', 'IN_APP')),
    recipient_masked VARCHAR(60) NOT NULL,
    patient_id UUID,
    payload JSONB NOT NULL,
    provider_message_id VARCHAR(80),
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    sent_at TIMESTAMPTZ,
    delivered_at TIMESTAMPTZ,
    error VARCHAR(300),
    status VARCHAR(10) NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED', 'SENT', 'DELIVERED', 'READ', 'FAILED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID NOT NULL,
    version INT NOT NULL DEFAULT 0,
    FOREIGN KEY (tenant_id, rule_id) REFERENCES notification_rule (tenant_id, id)
);

CREATE INDEX notification_rule_active_event_idx ON notification_rule (tenant_id, trigger_event)
    WHERE is_active AND deleted_at IS NULL;
CREATE INDEX notification_rule_template_idx ON notification_rule (tenant_id, template_code);
CREATE INDEX notification_log_rule_idx ON notification_log (tenant_id, rule_id);
CREATE INDEX notification_log_facility_status_idx
    ON notification_log (tenant_id, facility_id, status, created_at DESC);

SELECT enable_tenant_rls('notification_template_master');
SELECT enable_tenant_rls('notification_rule');
SELECT enable_tenant_rls('notification_log');
