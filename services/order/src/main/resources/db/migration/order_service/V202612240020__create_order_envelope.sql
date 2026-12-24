-- Encounters this service may order against; filled from encounter events, never by the app role.
CREATE TABLE encounter_reference (
    id uuid CONSTRAINT pk_encounter_reference PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    status varchar(10) NOT NULL CONSTRAINT ck_encounter_reference__status
        CHECK (status IN ('OPEN','FINISHED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_encounter_reference__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_encounter_reference__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE TABLE orderable_item_master (
    id uuid CONSTRAINT pk_orderable_item_master PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    code varchar(30) NOT NULL CONSTRAINT ck_orderable_item_master__code CHECK (code ~ '^[A-Z0-9][A-Z0-9_-]{0,29}$'),
    name varchar(150) NOT NULL CONSTRAINT ck_orderable_item_master__name CHECK (btrim(name) <> ''),
    category varchar(12) NOT NULL CONSTRAINT ck_orderable_item_master__category
        CHECK (category IN ('LAB','RADIOLOGY','PROCEDURE','NURSING','DIET','CONSULT','OTHER')),
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_orderable_item_master__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT uk_orderable_item_master__tenant_id_code UNIQUE (tenant_id, code),
    CONSTRAINT ck_orderable_item_master__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE TABLE service_order (
    id uuid CONSTRAINT pk_service_order PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    encounter_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    priority varchar(8) NOT NULL CONSTRAINT ck_service_order__priority
        CHECK (priority IN ('ROUTINE','URGENT','STAT')),
    status varchar(14) NOT NULL DEFAULT 'PLACED' CONSTRAINT ck_service_order__status
        CHECK (status IN ('PLACED','ACCEPTED','IN_PROGRESS','COMPLETED','CANCELLED','DISCONTINUED')),
    clinical_note varchar(1000),
    placed_at timestamptz NOT NULL,
    cancelled_at timestamptz,
    cancel_reason varchar(300),
    request_key uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_service_order__tenant_id_id UNIQUE (tenant_id, id),
    CONSTRAINT uk_service_order__tenant_id_request_key UNIQUE (tenant_id, request_key),
    CONSTRAINT fk_service_order__encounter_reference
        FOREIGN KEY (tenant_id, encounter_id) REFERENCES encounter_reference (tenant_id, id),
    CONSTRAINT ck_service_order__cancelled
        CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL AND cancel_reason IS NOT NULL)),
    CONSTRAINT ck_service_order__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);
CREATE INDEX ix_service_order__tenant_id_encounter_id ON service_order (tenant_id, encounter_id);

CREATE TABLE service_order_item (
    id uuid CONSTRAINT pk_service_order_item PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    service_order_id uuid NOT NULL,
    orderable_item_id uuid NOT NULL,
    status varchar(12) NOT NULL DEFAULT 'PLACED' CONSTRAINT ck_service_order_item__status
        CHECK (status IN ('PLACED','SCHEDULED','IN_PROGRESS','COMPLETED','CANCELLED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT fk_service_order_item__service_order
        FOREIGN KEY (tenant_id, service_order_id) REFERENCES service_order (tenant_id, id),
    CONSTRAINT fk_service_order_item__orderable_item_master
        FOREIGN KEY (tenant_id, orderable_item_id) REFERENCES orderable_item_master (tenant_id, id),
    CONSTRAINT uk_service_order_item__order_item UNIQUE (tenant_id, service_order_id, orderable_item_id),
    CONSTRAINT ck_service_order_item__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

SELECT enable_tenant_rls('encounter_reference');
SELECT enable_tenant_rls('orderable_item_master');
SELECT enable_tenant_rls('service_order');
SELECT enable_tenant_rls('service_order_item');
SELECT install_row_audit_guard('encounter_reference');
SELECT install_row_audit_guard('orderable_item_master');
SELECT install_row_audit_guard('service_order');
SELECT install_row_audit_guard('service_order_item');
COMMENT ON TABLE encounter_reference IS 'Encounters known from encounter events; read-only for the application role.';
COMMENT ON TABLE orderable_item_master IS 'Everything that can be ordered: tests, imaging, procedures, nursing, diet, consults.';
COMMENT ON TABLE service_order IS 'Order header placed against an open encounter; shared by all fulfilling modules.';
COMMENT ON TABLE service_order_item IS 'One orderable on an order; tracks fulfilment by the performing module.';
