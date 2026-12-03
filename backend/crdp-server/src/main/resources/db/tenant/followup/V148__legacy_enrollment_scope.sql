-- ADR 0009：研究入组与普通计划入组共用 fu_enrollment。research_enrollment_id 为空即普通计划入组；
-- 活动唯一键按「入组范围」区分：普通入组的范围为 0，同一患者同一活动键仍只允许一条在组；研究入组各有自己的编号。
--
-- 列与视图归随访目录（ADR 0010）：随访的调度、统计、设备切换、手工入组和旧客户端都经 fu_legacy_enrollment 访问普通入组，
-- 不依赖某个模块是否开通。指向 rs_enrollment 的外键在科研目录（V155）。
-- 以后给 fu_enrollment 加列，必须同时用 CREATE OR REPLACE 重建本视图（SELECT * 在建视图时展开列）。
ALTER TABLE fu_enrollment
  ADD COLUMN research_enrollment_id BIGINT NULL,
  ADD COLUMN enrollment_scope BIGINT GENERATED ALWAYS AS (IFNULL(research_enrollment_id,0)) STORED,
  DROP INDEX uk_fu_enrollment_active,
  ADD UNIQUE KEY uk_fu_enrollment_active(patient_id,active_key,enrollment_scope);

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW fu_legacy_enrollment AS
SELECT * FROM fu_enrollment WHERE research_enrollment_id IS NULL WITH CASCADED CHECK OPTION;
