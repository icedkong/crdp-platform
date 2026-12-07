-- RS-28（ADR 0010）：界面新建字段只开放给平台侧的账号（实施人员或平台管理员在租户视角里代为配置）。
-- 权限码 followup:field:create 由接口资源扫描（PLT-PERM-004）按 POST /api/hospital/form/fields 的注解自动
-- 登记 plt_api_resource，这里登记按钮（挂在「字段字典」菜单 37 下，hidden=1）与敏感权限；清单见 MenuManifest。
-- 敏感权限（PLT-SCOPE-004，与 V124 研究统计导出同口径）：默认不进可分配范围、不向任何角色补授——医院管理员
-- 默认拿不到（医院自助新增字段 A-FLD-010 维持延后），须平台端按租户放开（原因必填）后才能授予本院角色；
-- 平台侧经租户视角代为配置使用，不依赖这项授权。所以不写 plt_scope_template。
-- Excel 导入的新增行同此权限：持 followup:field:edit 的医院账号导入时，新增行失败、更新行不受影响（OQ-167）。

INSERT INTO plt_menu
  (id, parent_id, side, type, module_code, title, route_name, path, component, perm_code, icon, sort_no, hidden, status) VALUES
  (235, 37, 'HOSPITAL', 'BUTTON', 'followup', '新建字段', NULL, NULL, NULL, 'followup:field:create', NULL, 10, 1, 'ENABLED');

INSERT INTO plt_sensitive_perm(perm_code,name)
VALUES ('followup:field:create','新建字段字典（编码与口径由平台侧统一维护）');
