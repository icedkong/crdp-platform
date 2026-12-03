-- 研究入组的访问范围（ADR 0010）：科研数据须同时满足「项目成员」与「院内患者范围」。
-- rs_enrollment_access 一行 = 某位启用用户可见的某次研究入组。院内范围与数据范围改写器同一口径（病区 / 科室 / 负责科室 /
-- 自定义科室 / 仅本人及任务负责人，取启用角色的并集）；任务负责人分支取 fu_legacy_task，与研究任务无关。
-- 通知作业没有登录会话，按同一视图实时判断目标用户是否仍可见该任务（RS-12：撤权后旧通知不再透露参与事实）。
-- 这里是口径的 SQL 落点；Java 改写器（RestrictedScopeRewriter）另有一份，范围规则变更时两处同步修改并各自测试。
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

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW rs_notice_task_access AS
SELECT t.id AS task_id,a.enrollment_id,a.project_id,a.patient_id,a.user_id
FROM fu_task t
JOIN rs_enrollment_access a ON a.enrollment_id=t.research_enrollment_id
 AND a.project_id=t.research_project_id AND a.patient_id=t.patient_id;
