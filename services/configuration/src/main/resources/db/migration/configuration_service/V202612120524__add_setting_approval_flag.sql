ALTER TABLE config_key_master ADD COLUMN requires_approval boolean NOT NULL DEFAULT false;
COMMENT ON COLUMN config_key_master.requires_approval IS 'Whether an override requires a separate approver.';
