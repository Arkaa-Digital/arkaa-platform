CREATE FUNCTION patient_service.fn_registration_export_page(
    selected_facility uuid, before_created_at timestamptz, before_id uuid, page_size integer)
RETURNS TABLE (
    cursor_id uuid, cursor_created_at timestamptz, first_name varchar,
    middle_name varchar, last_name varchar, date_of_birth date, gender varchar)
LANGUAGE sql STABLE SECURITY INVOKER
AS $$
    SELECT p.id, p.created_at, p.first_name, p.middle_name, p.last_name, p.date_of_birth, p.gender
    FROM patient_service.patient_master p
    WHERE p.tenant_id = NULLIF(pg_catalog.current_setting('app.tenant_id', true), '')::uuid
      AND p.facility_id = selected_facility
      AND p.deleted_at IS NULL
      AND p.disclosure_classification = 'STANDARD'
      AND NOT (p.is_vip OR p.is_mlc OR p.is_unknown)
      AND page_size BETWEEN 1 AND 100
      AND ((before_created_at IS NULL AND before_id IS NULL)
        OR (before_created_at IS NOT NULL AND before_id IS NOT NULL
          AND (p.created_at, p.id) < (before_created_at, before_id)))
    ORDER BY p.created_at DESC, p.id DESC
    LIMIT GREATEST(0, LEAST(page_size, 100));
$$;

COMMENT ON FUNCTION patient_service.fn_registration_export_page(uuid, timestamptz, uuid, integer)
    IS 'Internal demographic projection. Call only after verifying selected facility, export permission and audit.';
REVOKE EXECUTE ON FUNCTION patient_service.fn_registration_export_page(uuid, timestamptz, uuid, integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION patient_service.fn_registration_export_page(uuid, timestamptz, uuid, integer) TO patient_service_app;
