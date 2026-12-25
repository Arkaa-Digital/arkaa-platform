CREATE TABLE audit_pending (
    id uuid DEFAULT gen_random_uuid() CONSTRAINT pk_audit_pending PRIMARY KEY,
    tenant_id uuid NOT NULL,
    facility_id uuid,
    module_code text NOT NULL,
    entity_type text NOT NULL,
    entity_id uuid,
    action text NOT NULL,
    source text NOT NULL,
    reason text,
    before_fields jsonb NOT NULL,
    after_fields jsonb NOT NULL,
    masked_fields text[] NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    deleted_at timestamptz,
    deleted_by uuid,
    version bigint NOT NULL DEFAULT 0
);
CREATE INDEX ix_audit_pending__tenant_created ON audit_pending (tenant_id, created_at, id);
SELECT enable_tenant_rls('audit_pending');
COMMENT ON TABLE audit_pending IS 'Redacted record changes awaiting central audit delivery.';

-- The writer can queue changes only through triggers installed by the migration role.
CREATE FUNCTION capture_record_change() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    caller_tenant text := current_setting('app.tenant_id', true);
    previous jsonb := to_jsonb(OLD);
    current_row jsonb := to_jsonb(NEW);
    metadata jsonb := coalesce(current_row, previous);
    actor uuid := coalesce(nullif(current_setting('app.actor_id', true), '')::uuid, (metadata->>'deleted_by')::uuid, (metadata->>'updated_by')::uuid,
                           (metadata->>'created_by')::uuid);
    kind text := TG_ARGV[1];
    record_id uuid := (metadata->>'id')::uuid;
    operation text := CASE TG_OP WHEN 'INSERT' THEN 'CREATE' WHEN 'DELETE' THEN 'DELETE' ELSE 'UPDATE' END;
    origin text := CASE current_setting('app.audit_source', true) WHEN 'SYSTEM' THEN 'SYSTEM' WHEN 'SCREEN' THEN 'SCREEN' ELSE 'API' END;
    explanation text;
    prior jsonb := '{}';
    latest jsonb := '{}';
    masked text[] := string_to_array(TG_ARGV[3], ',');
    field text;
BEGIN
    IF TG_TABLE_NAME = 'audit_log' THEN
        kind := metadata->>'entity_type';
        record_id := (metadata->>'entity_id')::uuid;
        operation := CASE metadata->>'action' WHEN 'PROVIDER_CREATED' THEN 'CREATE'
                     WHEN 'PROVIDER_DELETED' THEN 'DELETE' ELSE 'UPDATE' END;
        previous := metadata->'before_value';
        current_row := metadata->'after_value';
        latest := jsonb_build_object('operation', metadata->>'action');
    ELSIF TG_TABLE_NAME = 'patient_printed_document' THEN
        record_id := (metadata->>'patient_id')::uuid;
        operation := 'PRINT';
        origin := 'SCREEN';
        explanation := nullif(concat_ws(': ', metadata->>'reason_code', metadata->>'reason_text'), '');
    ELSIF TG_OP = 'INSERT' AND metadata->>'registration_source' = 'COUNTER' THEN
        origin := 'SCREEN';
    ELSIF TG_OP = 'INSERT' AND metadata->>'registration_source' = 'IMPORT' THEN
        origin := 'IMPORT';
    ELSIF TG_OP = 'UPDATE' AND previous->>'deleted_at' IS NULL AND current_row->>'deleted_at' IS NOT NULL THEN
        operation := 'DELETE';
    END IF;
    FOREACH field IN ARRAY string_to_array(TG_ARGV[2], ',') || masked LOOP
        IF previous->>field IS DISTINCT FROM current_row->>field THEN
            IF previous->>field IS NOT NULL THEN
                prior := prior || jsonb_build_object(field, CASE WHEN field = ANY(masked) THEN 'changed' ELSE previous->>field END);
            END IF;
            IF current_row->>field IS NOT NULL THEN
                latest := latest || jsonb_build_object(field, CASE WHEN field = ANY(masked) THEN 'changed' ELSE current_row->>field END);
            END IF;
        END IF;
    END LOOP;
    -- Bind only the outbox insert to the persisted row. Restore the caller scope below.
    PERFORM set_config('app.tenant_id', metadata->>'tenant_id', true);
    EXECUTE format('INSERT INTO %I.audit_pending
        (tenant_id,facility_id,module_code,entity_type,entity_id,action,source,reason,
         before_fields,after_fields,masked_fields,created_by,updated_by)
        VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$12)', TG_TABLE_SCHEMA)
        USING (metadata->>'tenant_id')::uuid, (metadata->>'facility_id')::uuid,
              TG_ARGV[0], kind, record_id, operation, origin, explanation, prior, latest, masked, actor;
    PERFORM set_config('app.tenant_id', coalesce(caller_tenant, ''), true);
    RETURN NULL;
END;
$$;
REVOKE EXECUTE ON FUNCTION capture_record_change() FROM PUBLIC;

-- Only named fields leave each table. The last column is the entity's maskedFields declaration.
DO $$
DECLARE
    item record;
BEGIN
    FOR item IN SELECT * FROM (VALUES
        ('organisation_service','tenant_master','TEN','TENANT_PROFILE','legal_name,display_name,status','primary_contact'),
        ('organisation_service','facility_master','TEN','FACILITY','name,facility_type,status,timezone','address'),
        ('organisation_service','department_master','TEN','DEPARTMENT','name,status',''),
        ('organisation_service','ward_master','TEN','WARD','name,status',''),
        ('organisation_service','bed_master','TEN','BED','name,status',''),
        ('configuration_service','config_value','CFG','SETTINGS','','value'),
        ('configuration_service','number_series_master','CFG','NUMBER_SERIES','series_code,pattern,reset_rule,is_active',''),
        ('configuration_service','global_indicator','MDM','GLOBAL_INDICATOR','display_label,is_active,is_shared',''),
        ('configuration_service','global_indicator_detail','MDM','GLOBAL_INDICATOR','display_label,is_active,is_deprecated',''),
        ('configuration_service','global_indicator_label','MDM','GLOBAL_INDICATOR','display_label',''),
        ('workflow_service','workflow_definition','HUB','PIPELINE','def_code,published_version,next_version',''),
        ('patient_service','patient_master','PAT','PATIENT','status','primary_mobile,secondary_mobile,guardian_mobile,email,abha_number,abha_address,aadhaar_number,aadhaar_blind_index,pan_number,passport_number'),
        ('patient_service','patient_relation','PAT','PATIENT_RELATION','relation_type','relation_mobile'),
        ('patient_service','patient_document','PAT','PATIENT_IDENTIFIER','document_type','document_number'),
        ('patient_service','patient_printed_document','PAT','PATIENT','document_type,reprint_no',''),
        ('practitioner_service','practitioner_master','PRC','PRACTITIONER','status,practitioner_type,engagement_type','full_name,mobile'),
        ('auth_service','audit_log','IAM','','enabled,display_name,provider_type','secret,client_secret,clientSecret')
    ) AS targets(service, tab, code, kind, visible, hidden)
    WHERE service = current_schema() LOOP
        IF to_regclass(format('%I.%I',item.service,item.tab)) IS NOT NULL THEN
            EXECUTE format('CREATE TRIGGER audit_change AFTER INSERT OR UPDATE OR DELETE ON %I.%I
                FOR EACH ROW EXECUTE FUNCTION %I.capture_record_change(%L,%L,%L,%L)',
                item.service,item.tab,item.service,item.code,item.kind,item.visible,item.hidden);
        END IF;
    END LOOP;
END;
$$;
