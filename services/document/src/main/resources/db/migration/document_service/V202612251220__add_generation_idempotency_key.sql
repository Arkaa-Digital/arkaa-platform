-- CORE-046: document generation deduplicates on (tenant, Idempotency-Key) (standard 02 §8).
-- Documents recorded before this change keep no key.
ALTER TABLE document_service.generated_document
    ADD COLUMN idempotency_key uuid,
    ADD CONSTRAINT uk_generated_document__tenant_id_idempotency_key UNIQUE (tenant_id, idempotency_key);
COMMENT ON COLUMN document_service.generated_document.idempotency_key IS 'Idempotency-Key of the generation request; one document per key in a tenant.';
