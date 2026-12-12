ALTER TABLE config_value ADD COLUMN is_cleared boolean NOT NULL DEFAULT false;
ALTER TABLE config_value ADD COLUMN request_key uuid;
ALTER TABLE config_value ADD COLUMN request_action varchar(8);
ALTER TABLE config_value ADD COLUMN request_expected varchar(36);
ALTER TABLE config_value ADD CONSTRAINT ck_config_value__request CHECK (
    (request_key IS NULL AND request_action IS NULL AND request_expected IS NULL) OR
    (request_key IS NOT NULL AND request_action IS NOT NULL AND request_expected IS NOT NULL
     AND request_action IN ('SET','CLEAR','ROLLBACK')));
COMMENT ON COLUMN config_value.is_cleared IS 'Latest cleared revision inherits from a less specific scope.';
COMMENT ON COLUMN config_value.request_key IS 'Deduplicates the request within the tenant.';
COMMENT ON COLUMN config_value.request_action IS 'Operation originally requested for this revision.';
COMMENT ON COLUMN config_value.request_expected IS 'Required prior revision supplied by the caller.';
