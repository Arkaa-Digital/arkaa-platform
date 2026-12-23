CREATE TABLE human_task (
    id uuid CONSTRAINT pk_human_task PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    kind varchar(16) NOT NULL,
    assignee_user uuid,
    assignee_role varchar(80),
    requester_id uuid NOT NULL,
    due_at timestamptz NOT NULL,
    decided_by uuid,
    decided_at timestamptz,
    decision varchar(12),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_human_task__assignment CHECK (
        (assignee_user IS NOT NULL AND assignee_role IS NULL)
        OR (assignee_user IS NULL AND assignee_role ~ '^[A-Z][A-Z0-9_-]*$' AND assignee_role IS NOT NULL)),
    CONSTRAINT ck_human_task__kind CHECK (kind IN ('HUMAN_TASK', 'APPROVAL')),
    CONSTRAINT ck_human_task__decision CHECK (
        (decision IS NULL AND decided_by IS NULL AND decided_at IS NULL)
        OR (decision IS NOT NULL AND decided_by IS NOT NULL AND decided_at IS NOT NULL AND
            ((kind = 'HUMAN_TASK' AND decision = 'COMPLETE') OR
             (kind = 'APPROVAL' AND decision IN ('APPROVE', 'REJECT') AND decided_by <> requester_id)))),
    CONSTRAINT ck_human_task__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

COMMENT ON TABLE human_task IS 'Facility-scoped workflow tasks assigned to a user or role.';
COMMENT ON COLUMN human_task.requester_id IS 'Original requester, excluded from deciding an approval.';

CREATE INDEX ix_human_task__user_inbox ON human_task (tenant_id, facility_id, assignee_user, due_at, id)
    WHERE decision IS NULL AND deleted_at IS NULL AND assignee_user IS NOT NULL;
CREATE INDEX ix_human_task__role_inbox ON human_task (tenant_id, facility_id, assignee_role, due_at, id)
    WHERE decision IS NULL AND deleted_at IS NULL AND assignee_role IS NOT NULL;

SELECT enable_tenant_rls('human_task');
SELECT install_row_audit_guard('human_task');
