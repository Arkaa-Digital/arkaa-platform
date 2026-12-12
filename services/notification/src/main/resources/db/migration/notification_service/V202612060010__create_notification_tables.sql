CREATE TABLE notification_template_master (
    id UUID CONSTRAINT pk_notification_template_master PRIMARY KEY,
    tenant_id UUID NOT NULL,
    facility_id UUID,
    template_code VARCHAR(40) NOT NULL,
    channel VARCHAR(10) NOT NULL CONSTRAINT ck_notification_template_master__channel CHECK (channel IN ('SMS', 'WHATSAPP', 'EMAIL', 'PUSH', 'IN_APP')),
    language VARCHAR(10) NOT NULL,
    subject VARCHAR(200) CONSTRAINT ck_notification_template_master__email_subject CHECK (subject IS NULL OR channel = 'EMAIL'),
    body TEXT NOT NULL,
    dlt_template_id VARCHAR(30) CONSTRAINT ck_notification_template_master__sms_registration CHECK (channel <> 'SMS' OR dlt_template_id IS NOT NULL),
    wa_template_name VARCHAR(60),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    deleted_by UUID,
    CONSTRAINT ck_notification_template_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT uk_notification_template_master__variant UNIQUE (tenant_id, template_code, channel, language)
);

CREATE TABLE notification_rule (
    id UUID CONSTRAINT pk_notification_rule PRIMARY KEY,
    tenant_id UUID NOT NULL,
    facility_id UUID,
    trigger_event VARCHAR(80) NOT NULL,
    condition_cel VARCHAR(500),
    recipient_type VARCHAR(20) NOT NULL
        CONSTRAINT ck_notification_rule__recipient_type CHECK (recipient_type IN ('PATIENT', 'ATTENDANT', 'PRACTITIONER', 'ROLE', 'USER')),
    recipient_ref VARCHAR(80),
    channel_priority TEXT[] NOT NULL CONSTRAINT ck_notification_rule__channel_priority CHECK (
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
    version BIGINT NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    deleted_by UUID,
    CONSTRAINT ck_notification_rule__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT uk_notification_rule__tenant_id_id UNIQUE (tenant_id, id)
);

CREATE TABLE notification_log (
    id UUID CONSTRAINT pk_notification_log PRIMARY KEY,
    tenant_id UUID NOT NULL,
    facility_id UUID NOT NULL,
    rule_id UUID,
    channel VARCHAR(10) NOT NULL CONSTRAINT ck_notification_log__channel CHECK (channel IN ('SMS', 'WHATSAPP', 'EMAIL', 'PUSH', 'IN_APP')),
    recipient_masked VARCHAR(60) NOT NULL,
    patient_id UUID,
    payload JSONB NOT NULL,
    provider_message_id VARCHAR(80),
    attempts INT NOT NULL DEFAULT 0 CONSTRAINT ck_notification_log__attempts CHECK (attempts >= 0),
    sent_at TIMESTAMPTZ,
    delivered_at TIMESTAMPTZ,
    error VARCHAR(300),
    status VARCHAR(10) NOT NULL DEFAULT 'QUEUED'
        CONSTRAINT ck_notification_log__status CHECK (status IN ('QUEUED', 'SENT', 'DELIVERED', 'READ', 'FAILED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by UUID NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    deleted_by UUID,
    CONSTRAINT ck_notification_log__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL)),
    CONSTRAINT fk_notification_log__notification_rule FOREIGN KEY (tenant_id, rule_id) REFERENCES notification_rule (tenant_id, id)
);

CREATE INDEX ix_notification_rule__tenant_id_trigger_event__active ON notification_rule (tenant_id, trigger_event)
    WHERE is_active AND deleted_at IS NULL;
CREATE INDEX ix_notification_rule__tenant_id_template_code ON notification_rule (tenant_id, template_code);
CREATE INDEX ix_notification_log__tenant_id_rule_id ON notification_log (tenant_id, rule_id);
CREATE INDEX ix_notification_log__tenant_id_facility_id_status_created_at
    ON notification_log (tenant_id, facility_id, status, created_at DESC);

SELECT enable_tenant_rls('notification_template_master');
SELECT enable_tenant_rls('notification_rule');
SELECT enable_tenant_rls('notification_log');

COMMENT ON TABLE notification_template_master IS 'Tenant notification templates by channel and language.';
COMMENT ON TABLE notification_rule IS 'Rules for routing notifications triggered by tenant events.';
COMMENT ON TABLE notification_log IS 'Facility notification delivery status and retry history.';

SELECT install_row_audit_guard('notification_template_master');
SELECT install_row_audit_guard('notification_rule');
SELECT install_row_audit_guard('notification_log');
