ALTER TABLE rpt_report
 ADD COLUMN research_enrollment_id BIGINT NULL,
 ADD COLUMN research_record_id BIGINT NULL,
 ADD COLUMN research_upload_digest CHAR(64) NULL,
 ADD UNIQUE KEY uk_rpt_research_upload (research_upload_digest),
 ADD KEY idx_rpt_research_record (research_enrollment_id,research_record_id,id),
 ADD CONSTRAINT fk_rpt_research_enrollment FOREIGN KEY (research_enrollment_id) REFERENCES rs_enrollment(id),
 ADD CONSTRAINT fk_rpt_research_record FOREIGN KEY (research_record_id) REFERENCES fu_record(id);

ALTER TABLE sys_file
 ADD COLUMN research_enrollment_id BIGINT NULL,
 ADD COLUMN research_record_id BIGINT NULL,
 ADD CONSTRAINT fk_file_research_enrollment FOREIGN KEY (research_enrollment_id) REFERENCES rs_enrollment(id),
 ADD CONSTRAINT fk_file_research_record FOREIGN KEY (research_record_id) REFERENCES fu_record(id);

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rpt_legacy_report AS
SELECT * FROM rpt_report WHERE research_enrollment_id IS NULL WITH CASCADED CHECK OPTION;

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rpt_legacy_report_link AS
SELECT l.* FROM rpt_report_link l JOIN rpt_legacy_report r ON r.id=l.report_id;

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rpt_legacy_report_file AS
SELECT f.* FROM rpt_report_file f JOIN rpt_legacy_report r ON r.id=f.report_id;

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rpt_legacy_indicator_value AS
SELECT v.* FROM rpt_indicator_value v JOIN rpt_legacy_report r ON r.id=v.report_id;

INSERT IGNORE INTO sys_role_menu(role_id,menu_id)
SELECT r.id,m.menu_id FROM sys_role r
JOIN (SELECT 9615 AS menu_id UNION ALL SELECT 9616 UNION ALL SELECT 9617) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
