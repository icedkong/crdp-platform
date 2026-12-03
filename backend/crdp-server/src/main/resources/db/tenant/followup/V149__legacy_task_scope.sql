-- 研究任务与普通随访任务共用 fu_task。research_enrollment_id 为空即普通任务；form_version 是研究记录提交时锁定的表单版本快照。
-- 旧调度、工作台、统计与任务接口都经 fu_legacy_task 访问普通任务，数据范围改写器的「任务负责人」分支同样取自该视图。
-- 列与视图归随访目录（ADR 0010）；指向 rs_enrollment / rs_project 的外键在科研目录（V155）。
-- 以后给 fu_task 加列，必须同时用 CREATE OR REPLACE 重建本视图。
ALTER TABLE fu_task
  ADD COLUMN research_enrollment_id BIGINT NULL,
  ADD COLUMN research_project_id BIGINT NULL,
  ADD COLUMN form_version INT NULL;

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW fu_legacy_task AS
SELECT * FROM fu_task WHERE research_enrollment_id IS NULL WITH CASCADED CHECK OPTION;
