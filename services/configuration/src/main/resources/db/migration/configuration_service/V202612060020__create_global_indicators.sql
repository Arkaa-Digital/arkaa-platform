CREATE TABLE global_indicator (
    id uuid CONSTRAINT pk_global_indicator PRIMARY KEY,
    tenant_id uuid NOT NULL CONSTRAINT ck_global_indicator__platform_tenant CHECK (tenant_id = '00000000-0000-0000-0000-000000000001'::uuid),
    is_shared boolean NOT NULL,
    indicator_code varchar(20) NOT NULL CONSTRAINT uk_global_indicator__indicator_code UNIQUE,
    indicator_name varchar(100) NOT NULL CONSTRAINT uk_global_indicator__indicator_name UNIQUE,
    category varchar(20) NOT NULL CONSTRAINT ck_global_indicator__category CHECK (category IN ('CLINICAL', 'ADMINISTRATIVE', 'FINANCIAL', 'HR', 'SYSTEM')),
    owner_module varchar(10) NOT NULL,
    country_code char(2),
    tenant_override boolean NOT NULL DEFAULT true,
    is_system_defined boolean NOT NULL DEFAULT true,
    is_active boolean NOT NULL DEFAULT true,
    sort_order integer NOT NULL,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT ck_global_indicator__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE TABLE global_indicator_detail (
    id uuid CONSTRAINT pk_global_indicator_detail PRIMARY KEY,
    indicator_id uuid NOT NULL CONSTRAINT fk_global_indicator_detail__global_indicator REFERENCES global_indicator (id),
    tenant_id uuid NOT NULL CONSTRAINT ck_global_indicator_detail__platform_tenant CHECK (tenant_id = '00000000-0000-0000-0000-000000000001'::uuid),
    is_shared boolean NOT NULL,
    detail_code varchar(20) NOT NULL CONSTRAINT uk_global_indicator_detail__detail_code UNIQUE,
    detail_value varchar(200) NOT NULL,
    display_label varchar(200) NOT NULL,
    display_label_local jsonb,
    short_code varchar(10),
    code_system varchar(100),
    external_code varchar(50),
    colour_tag varchar(7),
    is_default boolean NOT NULL DEFAULT false,
    sort_order integer NOT NULL,
    effective_from date,
    effective_to date,
    is_active boolean NOT NULL DEFAULT true,
    is_deprecated boolean NOT NULL DEFAULT false,
    demo_only boolean NOT NULL DEFAULT true,
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_global_indicator_detail__indicator_id_detail_value UNIQUE (indicator_id, detail_value),
    CONSTRAINT ck_global_indicator_detail__effective_dates CHECK (effective_to > effective_from),
    CONSTRAINT ck_global_indicator_detail__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE UNIQUE INDEX ix_global_indicator_detail__indicator_id__default
    ON global_indicator_detail (indicator_id) WHERE is_default;

CREATE TABLE global_indicator_label (
    id uuid CONSTRAINT pk_global_indicator_label PRIMARY KEY,
    tenant_id uuid NOT NULL,
    detail_id uuid NOT NULL CONSTRAINT fk_global_indicator_label__global_indicator_detail REFERENCES global_indicator_detail (id),
    display_label varchar(200) NOT NULL CONSTRAINT ck_global_indicator_label__nonblank CHECK (btrim(display_label) <> ''),
    facility_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by uuid NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    deleted_at timestamptz,
    deleted_by uuid,
    CONSTRAINT uk_global_indicator_label__tenant_id_detail_id UNIQUE (tenant_id, detail_id),
    CONSTRAINT ck_global_indicator_label__deleted_consistency CHECK ((deleted_at IS NULL) = (deleted_by IS NULL))
);

CREATE INDEX ix_global_indicator_label__detail_id ON global_indicator_label (detail_id);
SELECT enable_tenant_rls('global_indicator_label');

-- Platform operations own the catalogue; tenant sessions can read explicitly shared rows.
ALTER TABLE global_indicator ENABLE ROW LEVEL SECURITY;
ALTER TABLE global_indicator FORCE ROW LEVEL SECURITY;
ALTER TABLE global_indicator_detail ENABLE ROW LEVEL SECURITY;
ALTER TABLE global_indicator_detail FORCE ROW LEVEL SECURITY;

CREATE POLICY rls_global_indicator__operations ON global_indicator TO CURRENT_USER
    USING (true) WITH CHECK (true);
CREATE POLICY rls_global_indicator_detail__operations ON global_indicator_detail TO CURRENT_USER
    USING (true) WITH CHECK (true);
CREATE POLICY rls_global_indicator__tenant_isolation ON global_indicator FOR SELECT
    USING (is_shared AND nullif(current_setting('app.tenant_id', true), '') IS NOT NULL);
CREATE POLICY rls_global_indicator_detail__tenant_isolation ON global_indicator_detail FOR SELECT
    USING (is_shared AND EXISTS (SELECT 1 FROM global_indicator h WHERE h.id = indicator_id));

-- Phase 0 dictionary examples are demo-only. Ellipses and catalogue references are omitted.
WITH seed(position, code, title, category, owner, examples) AS (
    VALUES
    (1, 'GI-0001', 'Blood Group', 'CLINICAL', 'PAT', 'A+|A-|B+|B-|AB+|AB-|O+|O-|Unknown'),
    (2, 'GI-0002', 'Gender', 'ADMINISTRATIVE', 'PAT', 'Male|Female|Other|Unknown'),
    (3, 'GI-0003', 'Marital Status', 'ADMINISTRATIVE', 'PAT', 'Single|Married|Divorced|Widowed|Separated'),
    (4, 'GI-0004', 'Admission Type', 'CLINICAL', 'IPD', 'Elective|Emergency|Day Care|Transfer In|Referral'),
    (5, 'GI-0005', 'Discharge Type', 'CLINICAL', 'IPD', 'Normal|LAMA|DAMA|Absconded|Referred|Death'),
    (6, 'GI-0006', 'Patient Category', 'ADMINISTRATIVE', 'PAT', 'General|VIP|Staff|Staff Dependant|BPL|Senior Citizen|International'),
    (7, 'GI-0007', 'ID Proof Type', 'ADMINISTRATIVE', 'PAT', 'Aadhaar|PAN|Passport|Voter ID|Driving Licence|Ration Card|Employee ID'),
    (8, 'GI-0008', 'Specialisation', 'CLINICAL', 'PRC', 'General Medicine|Cardiology|Orthopaedics|Obstetrics & Gynaecology|Paediatrics'),
    (9, 'GI-0009', 'Visit Type', 'ADMINISTRATIVE', 'APT', 'New|Follow-up|Review|Emergency|Teleconsult|Procedure'),
    (10, 'GI-0010', 'Payment Mode', 'FINANCIAL', 'BILL', 'Cash|Card|UPI|NEFT/RTGS|Cheque|DD|Wallet'),
    (11, 'GI-0011', 'Discount Reason', 'FINANCIAL', 'BILL', 'Staff|Staff Relative|Poor Patient|Doctor Request|Parent Consultant|Management|Hospital|Compassionate|Patient Request|TPA Discount|TPA Deduction|Package Adjustment'),
    (12, 'GI-0012', 'Relation', 'ADMINISTRATIVE', 'PAT', 'Self|Spouse|Father|Mother|Son|Daughter|Sibling|Guardian|Friend|Other'),
    (13, 'GI-0013', 'Nationality', 'ADMINISTRATIVE', 'PAT', ''),
    (14, 'GI-0014', 'Religion', 'ADMINISTRATIVE', 'PAT', 'Hindu|Muslim|Christian|Sikh|Buddhist|Jain|Other|Not stated'),
    (15, 'GI-0015', 'Occupation', 'ADMINISTRATIVE', 'PAT', 'Government|Private|Self-employed|Farmer|Labourer|Student|Homemaker|Retired|Unemployed'),
    (16, 'GI-0016', 'Bed Class', 'CLINICAL', 'TEN', 'General|Semi-private|Private|Deluxe|Suite|ICU|NICU|PICU|HDU|Day Care'),
    (17, 'GI-0017', 'Diet Type', 'CLINICAL', 'DIET', 'Regular|Diabetic|Low Salt|Renal|Soft|Liquid|NPO|Jain|Vegetarian'),
    (18, 'GI-0018', 'Allergy Type', 'CLINICAL', 'EMR', 'Drug|Food|Environmental|Contrast|Latex|Other'),
    (19, 'GI-0019', 'Allergy Severity', 'CLINICAL', 'EMR', 'Mild|Moderate|Severe|Life-threatening'),
    (20, 'GI-0020', 'Sample Type', 'CLINICAL', 'LAB', 'Blood|Serum|Plasma|Urine|Stool|Sputum|Swab|Tissue|CSF|Fluid'),
    (21, 'GI-0021', 'Triage Category', 'CLINICAL', 'ER', 'Red|Orange|Yellow|Green|Black'),
    (22, 'GI-0022', 'MLC Type', 'CLINICAL', 'ER', 'RTA|Assault|Poisoning|Burns|Sexual Assault|Dog Bite|Fall|Other'),
    (23, 'GI-0023', 'Leave Type', 'HR', 'HR', 'Casual|Sick|Earned|Maternity|Paternity|Compensatory|Loss of Pay'),
    (24, 'GI-0024', 'Employment Type', 'HR', 'HR', 'Permanent|Contract|Visiting|Intern|Probation|Outsourced'),
    (25, 'GI-0025', 'Sterilisation Method', 'CLINICAL', 'CSSD', 'Autoclave|ETO|Plasma|Dry Heat|Chemical'),
    (26, 'GI-0026', 'Credit Note Reason', 'FINANCIAL', 'BILL', 'Billing Error|Service Not Rendered|Duplicate|Package Adjustment'),
    (27, 'GI-0027', 'Claim Reject / Deduction Reason', 'FINANCIAL', 'INS', 'Non-payable item|Room rent proportionate|Exclusion|Pre-existing|Missing document|Tariff difference|Co-pay'),
    (28, 'GI-0028', 'Designation', 'HR', 'HR', 'Doctor|Nurse|Pharmacist|Lab Technician|Admin|Accountant'),
    (29, 'GI-0029', 'Title', 'ADMINISTRATIVE', 'PAT', 'Mr|Mrs|Ms|Master|Baby|Baby of|Dr'),
    (30, 'GI-0030', 'Preferred Language', 'ADMINISTRATIVE', 'PAT', 'English|Hindi|Tamil|Telugu|Kannada|Malayalam|Marathi|Bengali|Gujarati|Odia|Punjabi'),
    (31, 'GI-0031', 'Payer Category', 'FINANCIAL', 'ENC', 'Cash|Corporate|TPA/Insurance|CGHS|ECHS|PM-JAY|State Scheme|Staff'),
    (32, 'GI-0032', 'Route of Administration', 'CLINICAL', 'MDM', 'Oral|IV|IM|SC|Topical|Inhalation|Sublingual|PR|PV|Nasal|Ophthalmic|Otic'),
    (33, 'GI-0033', 'Dosage Form', 'CLINICAL', 'MDM', 'Tablet|Capsule|Syrup|Suspension|Injection|Infusion|Cream|Ointment|Drops|Inhaler|Patch'),
    (34, 'GI-0034', 'Frequency', 'CLINICAL', 'EMR', 'OD|BD|TDS|QID|HS|SOS|STAT|1-0-1|1-1-1|0-0-1|Q4H|Q6H|Q8H|Weekly'),
    (35, 'GI-0035', 'Discharge Delay Reason', 'ADMINISTRATIVE', 'IPD', 'Summary pending|Bill pending|Insurer approval|Pharmacy returns|Patient payment|Transport|Family request'),
    (36, 'GI-0036', 'Sample Rejection Reason', 'CLINICAL', 'LAB', 'Haemolysed|Clotted|Insufficient|Unlabelled|Wrong container|Delayed'),
    (37, 'GI-0037', 'Incident Type', 'ADMINISTRATIVE', 'QLT', 'Medication error|Fall|Needle-stick|Wrong site|Equipment|Infection|Pressure injury|Other'),
    (38, 'GI-0038', 'Relation Type (name prefix)', 'ADMINISTRATIVE', 'PAT', 'S/O|D/O|W/O|C/O|H/O'),
    (39, 'GI-0039', 'Caste Category', 'ADMINISTRATIVE', 'PAT', 'General|OBC|SC|ST|Other'),
    (40, 'GI-0040', 'Consultation Type', 'ADMINISTRATIVE', 'OPD', 'Normal|Follow-up|Emergency|Review'),
    (41, 'GI-0041', 'Patient Document Type', 'ADMINISTRATIVE', 'PAT', 'Aadhaar|Passport|PAN|Driving License|Voter ID|Insurance Card|Employee ID|MLC Document|Other')
), headers AS (
    INSERT INTO global_indicator (id, tenant_id, is_shared, indicator_code, indicator_name, category, owner_module,
                                  sort_order, created_by, updated_by)
    SELECT ('019af086-4200-7000-8000-' || lpad(position::text, 12, '0'))::uuid,
           '00000000-0000-0000-0000-000000000001', true, code, title, category, owner, position,
           '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000001'
    FROM seed
    RETURNING id, indicator_code
), details AS (
    SELECT headers.id, val.label, val.ordinal, seed.position * 100 + val.ordinal AS detail_number
    FROM headers JOIN seed ON seed.code = headers.indicator_code
    CROSS JOIN LATERAL unnest(string_to_array(seed.examples, '|')) WITH ORDINALITY AS val(label, ordinal)
)
INSERT INTO global_indicator_detail
    (id, indicator_id, tenant_id, is_shared, detail_code, detail_value, display_label,
     sort_order, demo_only, created_by, updated_by)
SELECT ('019af086-4200-7001-8000-' || lpad(detail_number::text, 12, '0'))::uuid,
       id, '00000000-0000-0000-0000-000000000001', true, 'GID-' || lpad(detail_number::text, 5, '0'), label, label, ordinal, true,
       '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000001'
FROM details;

COMMENT ON TABLE global_indicator IS 'Platform catalogue of indicator definitions.';
COMMENT ON TABLE global_indicator_detail IS 'Options within a platform indicator definition.';
COMMENT ON TABLE global_indicator_label IS 'Tenant display label overrides for shared indicator options.';

SELECT install_row_audit_guard('global_indicator');
SELECT install_row_audit_guard('global_indicator_detail');
SELECT install_row_audit_guard('global_indicator_label');
