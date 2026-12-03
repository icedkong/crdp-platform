-- 研究记录与普通随访记录共用 fu_record。research_enrollment_id 为空即普通记录；research_submit_digest 用于研究记录的重复提交拦截，
-- 两个 idx_fu_record_rs_* 索引服务研究记录的「上一次取值」与历史查询。
-- 列、索引与视图归随访目录（ADR 0010）；指向 rs_enrollment / rs_project 的外键在科研目录（V155）。
-- 以后给 fu_record 加列，必须同时用 CREATE OR REPLACE 重建本视图。
ALTER TABLE fu_record
 ADD COLUMN research_enrollment_id BIGINT NULL,
 ADD COLUMN research_project_id BIGINT NULL,
 ADD COLUMN research_node_id BIGINT NULL,
 ADD COLUMN research_submit_digest CHAR(64) NULL,
 ADD INDEX idx_fu_record_rs_previous (research_project_id,patient_id,form_code,status,visit_date,id),
 ADD INDEX idx_fu_record_rs_history (research_enrollment_id,id);

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW fu_legacy_record AS
SELECT * FROM fu_record WHERE research_enrollment_id IS NULL WITH CASCADED CHECK OPTION;
