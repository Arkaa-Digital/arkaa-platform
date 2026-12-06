CREATE TABLE event_publication (
    id uuid PRIMARY KEY,
    listener_id text NOT NULL,
    event_type text NOT NULL,
    serialized_event text NOT NULL,
    publication_date timestamptz NOT NULL,
    completion_date timestamptz,
    status text,
    completion_attempts integer,
    last_resubmission_date timestamptz,
    tenant_id uuid NOT NULL DEFAULT nullif(current_setting('app.tenant_id', true), '')::uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL DEFAULT nullif(current_setting('app.actor_id', true), '')::uuid,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL DEFAULT nullif(current_setting('app.actor_id', true), '')::uuid,
    version bigint NOT NULL DEFAULT 0
);
CREATE INDEX event_publication_pending_idx ON event_publication (tenant_id, publication_date)
    WHERE completion_date IS NULL;
CREATE INDEX event_publication_hash_idx ON event_publication USING hash(serialized_event);
SELECT enable_tenant_rls('event_publication');

CREATE FUNCTION audit_event_publication_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.updated_at := now();
    NEW.updated_by := nullif(current_setting('app.actor_id', true), '')::uuid;
    NEW.version := OLD.version + 1;
    RETURN NEW;
END;
$$;
CREATE TRIGGER event_publication_update BEFORE UPDATE ON event_publication
    FOR EACH ROW EXECUTE FUNCTION audit_event_publication_update();
