CREATE TABLE patient_master (id uuid DEFAULT gen_random_uuid(), tenant_id uuid,
    created_by uuid, updated_by uuid, primary_mobile text NOT NULL, registration_source text);
