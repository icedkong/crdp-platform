-- RS-06：一个项目中的每次入组独立留痕；退出释放活动槽，重复请求由本院唯一键兜底。
-- 本脚本同时建立随访核心表指向研究表的外键（核心表的列已在 followup V148～V151 加好），
-- 并补登入组、记录、报告三类权限的默认授权。模块未开通时接口仍返回 40301，授权不等于开通。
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
  ADD CONSTRAINT fk_fu_research_enrollment FOREIGN KEY(research_enrollment_id) REFERENCES rs_enrollment(id);

ALTER TABLE fu_task
  ADD CONSTRAINT fk_fu_task_research_enrollment FOREIGN KEY (research_enrollment_id) REFERENCES rs_enrollment(id),
  ADD CONSTRAINT fk_fu_task_research_project FOREIGN KEY (research_project_id) REFERENCES rs_project(id);

ALTER TABLE fu_record
  ADD CONSTRAINT fk_fu_record_rs_enrollment FOREIGN KEY (research_enrollment_id) REFERENCES rs_enrollment(id),
  ADD CONSTRAINT fk_fu_record_rs_project FOREIGN KEY (research_project_id) REFERENCES rs_project(id);

ALTER TABLE rpt_report
  ADD CONSTRAINT fk_rpt_research_enrollment FOREIGN KEY (research_enrollment_id) REFERENCES rs_enrollment(id),
  ADD CONSTRAINT fk_rpt_research_record FOREIGN KEY (research_record_id) REFERENCES fu_record(id);

ALTER TABLE sys_file
  ADD CONSTRAINT fk_file_research_enrollment FOREIGN KEY (research_enrollment_id) REFERENCES rs_enrollment(id),
  ADD CONSTRAINT fk_file_research_record FOREIGN KEY (research_record_id) REFERENCES fu_record(id);

-- 入组（9606～9608）、研究记录（9612～9614）、研究报告（9615～9617）的默认授权
INSERT IGNORE INTO sys_role_menu(role_id,menu_id)
SELECT r.id,m.menu_id FROM sys_role r
JOIN (SELECT 9606 AS menu_id UNION ALL SELECT 9607 UNION ALL SELECT 9608
      UNION ALL SELECT 9612 UNION ALL SELECT 9613 UNION ALL SELECT 9614
      UNION ALL SELECT 9615 UNION ALL SELECT 9616 UNION ALL SELECT 9617) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
