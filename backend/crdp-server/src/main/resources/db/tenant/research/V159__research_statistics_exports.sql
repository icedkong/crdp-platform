-- 通知和统计使用相同的研究入组访问范围。
CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rs_enrollment_access AS
SELECT e.id AS enrollment_id,e.project_id,p.id AS patient_id,m.user_id
FROM rs_enrollment e
JOIN pt_patient p ON p.id=e.patient_id AND p.deleted=0
JOIN rs_project_member m ON m.project_id=e.project_id
JOIN sys_user u ON u.id=m.user_id AND u.status='ENABLED'
WHERE EXISTS (
  SELECT 1 FROM sys_user_role ur
  JOIN sys_role r ON r.id=ur.role_id AND r.status='ENABLED'
  JOIN sys_role_scope s ON s.role_id=r.id
  WHERE ur.user_id=u.id AND (
    s.scope_type='ALL'
    OR (s.scope_type='WARD' AND EXISTS (
      SELECT 1 FROM sys_user_ward uw WHERE uw.user_id=u.id AND uw.ward_id=p.ward_id))
    OR (s.scope_type='DEPT' AND u.main_dept_id=p.dept_id)
    OR (s.scope_type='RESPONSIBLE_DEPT' AND EXISTS (
      SELECT 1 FROM sys_user_dept_scope ud WHERE ud.user_id=u.id AND ud.dept_id=p.dept_id))
    OR (s.scope_type='CUSTOM_DEPT' AND EXISTS (
      SELECT 1 FROM sys_role_scope_dept sd WHERE sd.role_id=r.id AND sd.dept_id=p.dept_id))
    OR (s.scope_type IN ('SELF','RESPONSIBLE_PATIENT') AND (
      p.responsible_user_id=u.id OR EXISTS (
        SELECT 1 FROM fu_legacy_task lt WHERE lt.patient_id=p.id AND lt.assignee_id=u.id)))
  )
);

CREATE OR REPLACE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rs_notice_task_access AS
SELECT t.id AS task_id,a.enrollment_id,a.project_id,a.patient_id,a.user_id
FROM fu_task t
JOIN rs_enrollment_access a ON a.enrollment_id=t.research_enrollment_id
 AND a.project_id=t.research_project_id AND a.patient_id=t.patient_id;

CREATE TABLE rs_stats_export (
  export_id BIGINT NOT NULL PRIMARY KEY,
  project_id BIGINT NOT NULL,
  KEY idx_rs_stats_export_project (project_id,export_id),
  FOREIGN KEY (export_id) REFERENCES job_export(id) ON DELETE CASCADE,
  FOREIGN KEY (project_id) REFERENCES rs_project(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE rs_stats_export_row (
  export_id BIGINT NOT NULL,
  item_id BIGINT NOT NULL,
  enrollment_id BIGINT NOT NULL,
  record_id BIGINT NULL,
  PRIMARY KEY (export_id,item_id),
  FOREIGN KEY (export_id) REFERENCES rs_stats_export(export_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT IGNORE INTO sys_role_menu(role_id,menu_id)
SELECT r.id,m.menu_id FROM sys_role r
JOIN (SELECT 9621 AS menu_id UNION ALL SELECT 9622 UNION ALL SELECT 9623) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
