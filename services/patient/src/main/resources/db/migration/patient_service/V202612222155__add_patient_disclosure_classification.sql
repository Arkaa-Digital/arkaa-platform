ALTER TABLE patient_service.patient_master
    ADD COLUMN disclosure_classification varchar(12) NOT NULL DEFAULT 'UNKNOWN',
    ADD CONSTRAINT ck_patient_master__disclosure_classification
        CHECK (disclosure_classification IN ('UNKNOWN', 'STANDARD', 'RESTRICTED'));

COMMENT ON COLUMN patient_service.patient_master.disclosure_classification IS
    'Trusted administrative classification. Registration and import default to UNKNOWN.';

CREATE FUNCTION patient_service.fn_guard_patient_disclosure_classification()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF current_user = 'patient_service_owner' THEN
        RETURN NEW;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.disclosure_classification IS NOT DISTINCT FROM 'UNKNOWN' THEN
            RETURN NEW;
        END IF;
    ELSIF NEW.disclosure_classification IS NOT DISTINCT FROM OLD.disclosure_classification THEN
        RETURN NEW;
    END IF;

    RAISE EXCEPTION 'Registration cannot classify a patient for disclosure'
        USING ERRCODE = '42501';
END;
$$;

CREATE TRIGGER tg_patient_master__guard_disclosure_classification
    BEFORE INSERT OR UPDATE OF disclosure_classification
    ON patient_service.patient_master
    FOR EACH ROW EXECUTE FUNCTION patient_service.fn_guard_patient_disclosure_classification();
