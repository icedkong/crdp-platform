-- 一个项目中的每次入组独立留痕；退出释放活动槽，重复请求由本院唯一键兜底。
CREATE TABLE rs_enrollment (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  project_id BIGINT NOT NULL,
  patient_id BIGINT NOT NULL,
  protocol_id BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  version INT NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  exited_by BIGINT NULL,
  exited_at DATETIME(3) NULL,
  active_patient BIGINT GENERATED ALWAYS AS (IF(status='ACTIVE',patient_id,NULL)) STORED,
  UNIQUE KEY uk_rs_active_patient(project_id,active_patient),
  KEY idx_rs_enrollment_history(patient_id,id),
  CONSTRAINT ck_rs_enroll_state CHECK (status IN ('ACTIVE','EXITED')),
  FOREIGN KEY (project_id) REFERENCES rs_project(id),
  FOREIGN KEY (protocol_id) REFERENCES rs_protocol(id),
  FOREIGN KEY (patient_id) REFERENCES pt_patient(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE fu_enrollment
  ADD COLUMN research_enrollment_id BIGINT NULL,
  ADD COLUMN enrollment_scope BIGINT GENERATED ALWAYS AS (IFNULL(research_enrollment_id,0)) STORED,
  DROP INDEX uk_fu_enrollment_active,
  ADD UNIQUE KEY uk_fu_enrollment_active(patient_id,active_key,enrollment_scope),
  ADD CONSTRAINT fk_fu_research_enrollment FOREIGN KEY(research_enrollment_id) REFERENCES rs_enrollment(id);

-- 原有调度、统计、设备切换、手工入组和旧客户端仅操作普通计划入组。
CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW fu_legacy_enrollment AS
SELECT * FROM fu_enrollment WHERE research_enrollment_id IS NULL WITH CASCADED CHECK OPTION;

INSERT IGNORE INTO sys_role_menu(role_id,menu_id)
SELECT r.id,m.menu_id FROM sys_role r
JOIN (SELECT 9606 AS menu_id UNION ALL SELECT 9607 UNION ALL SELECT 9608) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
