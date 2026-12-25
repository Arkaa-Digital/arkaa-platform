-- PAT-101: an issued registration card or slip is never changed or removed. The application role
-- loses UPDATE and DELETE, and a trigger refuses both, and TRUNCATE, for every role.
CREATE FUNCTION reject_printed_document_change() RETURNS trigger
LANGUAGE plpgsql SET timezone = 'UTC' AS $$
BEGIN
    RAISE EXCEPTION 'Printed documents are append-only';
END;
$$;

CREATE TRIGGER patient_printed_document_immutable BEFORE UPDATE OR DELETE ON patient_printed_document
FOR EACH ROW EXECUTE FUNCTION reject_printed_document_change();
CREATE TRIGGER patient_printed_document_no_truncate BEFORE TRUNCATE ON patient_printed_document
FOR EACH STATEMENT EXECUTE FUNCTION reject_printed_document_change();

REVOKE UPDATE, DELETE, TRUNCATE ON patient_printed_document FROM patient_service_app;
