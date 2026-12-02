-- 既有开通租户补登操作权限；项目负责人身份仍以本院项目成员表为准。
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT id, 9602 FROM sys_role WHERE built_in = 1 AND code = 'TENANT_ADMIN';
