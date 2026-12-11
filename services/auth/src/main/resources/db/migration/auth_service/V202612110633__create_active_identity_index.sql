CREATE INDEX CONCURRENTLY ix_user_master__active_subject ON user_master (tenant_id, identity_subject)
    WHERE enabled AND deleted_at IS NULL;
