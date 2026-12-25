CREATE INDEX ix_audit_log__record_history ON audit_service.audit_log
    (tenant_id, entity_type, entity_id, occurred_at DESC, chain_position DESC);
