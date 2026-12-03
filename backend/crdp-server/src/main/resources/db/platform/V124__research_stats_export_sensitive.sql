-- F5（ADR 0010）：研究统计导出含在组患者的数据，与「患者与业务数据导出」（V18）同属敏感权限——
-- 默认不进可分配范围、不向角色补授，须平台端按租户放开（原因必填）后才能授予角色（PLT-SCOPE-004）。
INSERT INTO plt_sensitive_perm(perm_code,name)
VALUES ('research:stats:export','研究统计导出（含在组患者数据）');

-- 敏感项不能预置进模板（PLT-SCOPE-003）：撤掉 V122 为「导出研究统计」按钮（9622）预置的默认可分配行
DELETE FROM plt_scope_template WHERE module_code='research' AND menu_id=9622;
