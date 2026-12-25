-- Run as the database administrator before migrations, then again before starting the services.
DO $$
DECLARE
    service_schema text;
    owner_role text;
    app_role text;
    reference_role text;
    reference_table text;
    relation record;
BEGIN
    REVOKE CREATE ON SCHEMA public FROM PUBLIC;

    FOREACH service_schema IN ARRAY ARRAY[
        'audit_service', 'auth_service', 'configuration_service', 'document_service', 'encounter_service', 'file_service', 'licence_service',
        'notification_service', 'order_service', 'organisation_service', 'patient_service', 'practitioner_service', 'workflow_service'
    ] LOOP
        owner_role := service_schema || '_owner';
        app_role := service_schema || '_app';

        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = owner_role) THEN
            EXECUTE format('CREATE ROLE %I NOLOGIN NOBYPASSRLS', owner_role);
        END IF;
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
            EXECUTE format('CREATE ROLE %I NOLOGIN NOBYPASSRLS', app_role);
        END IF;
        IF EXISTS (
            SELECT 1 FROM pg_roles
            WHERE rolname IN (owner_role, app_role)
              AND (rolsuper OR rolbypassrls OR rolcreatedb OR rolcreaterole OR rolreplication)
        ) THEN
            RAISE EXCEPTION 'Service roles must not have cluster privileges for %', service_schema;
        END IF;

        EXECUTE format('CREATE SCHEMA IF NOT EXISTS %I AUTHORIZATION %I', service_schema, owner_role);
        IF NOT EXISTS (
            SELECT 1 FROM pg_namespace n JOIN pg_roles r ON r.oid = n.nspowner
            WHERE n.nspname = service_schema AND r.rolname = owner_role
        ) THEN
            RAISE EXCEPTION 'Unexpected schema owner for %', service_schema;
        END IF;

        EXECUTE format('ALTER ROLE %I SET search_path TO %I', owner_role, service_schema);
        EXECUTE format('ALTER ROLE %I SET search_path TO %I', app_role, service_schema);
        EXECUTE format('REVOKE ALL ON SCHEMA %I FROM PUBLIC, %I', service_schema, app_role);
        EXECUTE format('GRANT USAGE ON SCHEMA %I TO %I', service_schema, app_role);

        FOR relation IN
            SELECT c.relname, c.relkind
            FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = service_schema AND c.relkind IN ('r', 'p', 'S')
              AND NOT c.relispartition
        LOOP
            IF relation.relkind = 'S' THEN
                EXECUTE format('GRANT USAGE ON SEQUENCE %I.%I TO %I',
                               service_schema, relation.relname, app_role);
            ELSE
                EXECUTE format('REVOKE ALL ON TABLE %I.%I FROM %I',
                               service_schema, relation.relname, app_role);
                IF relation.relname = 'audit_pending' THEN CONTINUE; END IF;
                IF (service_schema = 'practitioner_service' AND relation.relname IN ('department_location', 'credential_approval'))
                    OR (service_schema = 'encounter_service' AND relation.relname = 'patient_reference')
                    OR (service_schema = 'order_service' AND relation.relname = 'encounter_reference')
                    OR (service_schema IN ('auth_service', 'patient_service') AND relation.relname = 'facility_label') THEN
                    EXECUTE format('GRANT SELECT ON TABLE %I.%I TO %I', service_schema, relation.relname, app_role);
                ELSIF service_schema = 'patient_service' AND relation.relname = 'patient_import_allocation' THEN
                    GRANT SELECT ON patient_service.patient_import_allocation TO patient_service_app;
                ELSIF service_schema = 'patient_service' AND relation.relname = 'patient_uhid_series' THEN
                    GRANT SELECT, UPDATE (next_value, updated_by) ON patient_service.patient_uhid_series
                        TO patient_service_app;
                ELSIF service_schema = 'patient_service' AND relation.relname = 'patient_printed_document' THEN
                    -- Printed documents are append-only (PAT-101); the application never changes one.
                    GRANT SELECT, INSERT ON patient_service.patient_printed_document TO patient_service_app;
                ELSIF service_schema = 'patient_service' AND relation.relname = 'patient_duplicate_candidate' THEN
                    GRANT SELECT, INSERT ON patient_service.patient_duplicate_candidate TO patient_service_app;
                ELSIF relation.relname IN ('audit_log', 'patient_access') THEN
                    EXECUTE format('GRANT SELECT, INSERT ON TABLE %I.%I TO %I',
                                   service_schema, relation.relname, app_role);
                ELSIF relation.relname <> 'flyway_schema_history' THEN
                    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE %I.%I TO %I',
                                   service_schema, relation.relname, app_role);
                END IF;
            END IF;
        END LOOP;

        IF service_schema = 'document_service'
            AND to_regprocedure('document_service.verify_document(text)') IS NOT NULL THEN
            GRANT EXECUTE ON FUNCTION document_service.verify_document(text) TO document_service_app;
        END IF;

        IF service_schema = 'organisation_service'
            AND to_regprocedure('organisation_service.list_tenant_ids()') IS NOT NULL THEN
            GRANT EXECUTE ON FUNCTION organisation_service.list_tenant_ids() TO organisation_service_app;
        END IF;
    END LOOP;

    -- Event consumers that keep read-only reference tables (CORE-036) write through their own role:
    -- the reference table and the inbox only, never the application tables.
    FOREACH service_schema IN ARRAY ARRAY['encounter_service', 'order_service', 'auth_service', 'patient_service',
                                       'document_service'] LOOP
        reference_role := service_schema || '_reference';
        reference_table := CASE service_schema
            WHEN 'encounter_service' THEN 'patient_reference'
            WHEN 'auth_service' THEN 'facility_label'
            WHEN 'patient_service' THEN 'facility_label'
            WHEN 'document_service' THEN 'document_template_master'
            ELSE 'encounter_reference' END;
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = reference_role) THEN
            EXECUTE format('CREATE ROLE %I NOLOGIN NOBYPASSRLS', reference_role);
        END IF;
        IF EXISTS (
            SELECT 1 FROM pg_roles
            WHERE rolname = reference_role
              AND (rolsuper OR rolbypassrls OR rolcreatedb OR rolcreaterole OR rolreplication)
        ) THEN
            RAISE EXCEPTION 'Service roles must not have cluster privileges for %', service_schema;
        END IF;
        EXECUTE format('ALTER ROLE %I SET search_path TO %I', reference_role, service_schema);
        EXECUTE format('REVOKE ALL ON SCHEMA %I FROM %I', service_schema, reference_role);
        EXECUTE format('GRANT USAGE ON SCHEMA %I TO %I', service_schema, reference_role);
        FOR relation IN
            SELECT c.relname
            FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = service_schema AND c.relkind IN ('r', 'p')
        LOOP
            EXECUTE format('REVOKE ALL ON TABLE %I.%I FROM %I',
                           service_schema, relation.relname, reference_role);
            IF relation.relname = reference_table AND service_schema = 'document_service' THEN
                -- Default templates are only ever added (PAT-101); the consumer never changes one.
                EXECUTE format('GRANT SELECT, INSERT ON TABLE %I.%I TO %I',
                               service_schema, relation.relname, reference_role);
            ELSIF relation.relname = reference_table THEN
                EXECUTE format('GRANT SELECT, INSERT, UPDATE ON TABLE %I.%I TO %I',
                               service_schema, relation.relname, reference_role);
            ELSIF relation.relname = 'processed_event' THEN
                EXECUTE format('GRANT SELECT, INSERT ON TABLE %I.%I TO %I',
                               service_schema, relation.relname, reference_role);
            END IF;
        END LOOP;
    END LOOP;
END;
$$;
