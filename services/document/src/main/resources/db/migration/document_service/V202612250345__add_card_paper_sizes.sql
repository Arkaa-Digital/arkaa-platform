-- PAT-101: the registration card prints on a CR80 card (85.6 x 54 mm) by default and on A6 paper
-- as the second template a facility may choose (decision Q3).
ALTER TABLE document_service.document_template_master
    DROP CONSTRAINT ck_document_template_master__paper_size,
    ADD CONSTRAINT ck_document_template_master__paper_size CHECK
        (paper_size IN ('A4', 'A5', 'A6', 'CR80', 'THERMAL_80', 'THERMAL_58', 'LABEL_50x25', 'WRISTBAND'));
