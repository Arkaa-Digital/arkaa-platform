-- CORE-044: the organisation service relays its outbox per tenant, so it needs the tenant ids.
-- Only the definer function may read across tenants, and it returns ids only; the application
-- role keeps forced tenant isolation on tenant_master.
CREATE POLICY rls_tenant_master__tenant_listing ON organisation_service.tenant_master FOR SELECT TO CURRENT_USER
    USING (pg_catalog.current_setting('app.tenant_listing', true) = 'on');

CREATE FUNCTION organisation_service.list_tenant_ids()
    RETURNS TABLE (tenant_id uuid)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog
AS $$
DECLARE
    previous_listing text := current_setting('app.tenant_listing', true);
BEGIN
    PERFORM set_config('app.tenant_listing', 'on', true);
    RETURN QUERY
        SELECT t.id FROM organisation_service.tenant_master t
        WHERE t.deleted_at IS NULL
        ORDER BY t.id;
    PERFORM set_config('app.tenant_listing', coalesce(previous_listing, ''), true);
END;
$$;
REVOKE ALL ON FUNCTION organisation_service.list_tenant_ids() FROM PUBLIC;

COMMENT ON FUNCTION organisation_service.list_tenant_ids()
    IS 'Tenant ids for per-tenant outbox relay and maintenance; ids only, no tenant details.';
