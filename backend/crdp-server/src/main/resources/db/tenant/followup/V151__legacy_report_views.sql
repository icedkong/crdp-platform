-- 研究报告单与普通报告单共用 rpt_report / sys_file。research_enrollment_id 为空即普通报告单；
-- research_upload_digest 是研究报告上传的幂等摘要（本院唯一）。
-- 列、索引与四个 rpt_legacy_* 视图归随访目录（ADR 0010）：报告单的录入、待归档区、检索与统计都经这些视图访问普通报告单。
-- 指向 rs_enrollment / fu_record 的外键在科研目录（V155）。
-- 以后给 rpt_report 加列，必须同时用 CREATE OR REPLACE 重建这些视图。
ALTER TABLE rpt_report
 ADD COLUMN research_enrollment_id BIGINT NULL,
 ADD COLUMN research_record_id BIGINT NULL,
 ADD COLUMN research_upload_digest CHAR(64) NULL,
 ADD UNIQUE KEY uk_rpt_research_upload (research_upload_digest),
 ADD KEY idx_rpt_research_record (research_enrollment_id,research_record_id,id);

ALTER TABLE sys_file
 ADD COLUMN research_enrollment_id BIGINT NULL,
 ADD COLUMN research_record_id BIGINT NULL;

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rpt_legacy_report AS
SELECT * FROM rpt_report WHERE research_enrollment_id IS NULL WITH CASCADED CHECK OPTION;

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rpt_legacy_report_link AS
SELECT l.* FROM rpt_report_link l JOIN rpt_legacy_report r ON r.id=l.report_id;

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rpt_legacy_report_file AS
SELECT f.* FROM rpt_report_file f JOIN rpt_legacy_report r ON r.id=f.report_id;

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rpt_legacy_indicator_value AS
SELECT v.* FROM rpt_indicator_value v JOIN rpt_legacy_report r ON r.id=v.report_id;
