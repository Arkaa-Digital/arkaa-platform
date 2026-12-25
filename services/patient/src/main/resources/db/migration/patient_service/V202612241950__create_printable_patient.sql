-- PAT-101: what a registration card or slip may print, for active patients the caller may see.
-- Identifiers leave the database masked only: mobile and ABHA keep their last digits, Aadhaar is
-- already kept masked (decision Q1).
CREATE VIEW printable_patient WITH (security_invoker=true, security_barrier=true) AS
SELECT v.id, v.tenant_id, v.facility_id, v.uhid, v.full_name, v.gender, v.date_of_birth,
       coalesce(extract(year from age(current_date, v.date_of_birth))::int, v.age_years) AS years,
       v.date_of_birth IS NULL AS age_estimated,
       CASE WHEN v.primary_mobile ~ '^[0-9]{10}$'
            THEN left(v.primary_mobile,2)||'XXXXXX'||right(v.primary_mobile,2) END AS masked_mobile,
       p.aadhaar_masked,
       CASE WHEN p.abha_number ~ '^[0-9]{2}-?[0-9]{4}-?[0-9]{4}-?[0-9]{4}$'
            THEN 'XX-XXXX-XXXX-'||right(p.abha_number,4) END AS abha_masked
FROM visible_patient v
JOIN patient_master p ON p.tenant_id = v.tenant_id AND p.id = v.id
WHERE v.status = 'ACTIVE';

GRANT SELECT ON printable_patient TO patient_service_app;
