-- 保留已授予的查看权限，在同一菜单编号登记整页录入路由。
UPDATE plt_menu SET type='MENU',route_name='ResearchRecordForm',
 path='/research/patients/:id/enrollments/:enrollmentId/records/:recordId',
 component='research/record/index'
WHERE id=9612 AND perm_code='research:record:view';
