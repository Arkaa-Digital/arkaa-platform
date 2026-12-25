CREATE TABLE audit_log (id uuid DEFAULT gen_random_uuid(), tenant_id uuid, created_by uuid,
    entity_id uuid, entity_type text, action text, after_value jsonb);
