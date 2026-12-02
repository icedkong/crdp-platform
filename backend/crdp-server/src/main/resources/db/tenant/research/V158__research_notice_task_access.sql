-- 通知作业没有登录会话，按与患者数据范围相同的角色并集实时检查目标用户。
CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rs_notice_task_access AS
SELECT t.id AS task_id,e.id AS enrollment_id,e.project_id,p.id AS patient_id,m.user_id
FROM fu_task t
JOIN rs_enrollment e ON e.id=t.research_enrollment_id AND e.project_id=t.research_project_id AND e.patient_id=t.patient_id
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
