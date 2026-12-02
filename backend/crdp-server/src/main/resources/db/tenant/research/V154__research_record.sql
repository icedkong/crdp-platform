ALTER TABLE fu_record
 ADD COLUMN research_enrollment_id BIGINT NULL,
 ADD COLUMN research_project_id BIGINT NULL,
 ADD COLUMN research_node_id BIGINT NULL,
 ADD COLUMN research_submit_digest CHAR(64) NULL,
 ADD CONSTRAINT fk_fu_record_rs_enrollment FOREIGN KEY (research_enrollment_id) REFERENCES rs_enrollment(id),
 ADD CONSTRAINT fk_fu_record_rs_project FOREIGN KEY (research_project_id) REFERENCES rs_project(id),
 ADD INDEX idx_fu_record_rs_previous (research_project_id,patient_id,form_code,status,visit_date,id),
 ADD INDEX idx_fu_record_rs_history (research_enrollment_id,id);

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW fu_legacy_record AS
SELECT * FROM fu_record WHERE research_enrollment_id IS NULL WITH CASCADED CHECK OPTION;

INSERT IGNORE INTO sys_role_menu(role_id,menu_id)
SELECT r.id,m.menu_id FROM sys_role r
JOIN (SELECT 9612 AS menu_id UNION ALL SELECT 9613 UNION ALL SELECT 9614) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
