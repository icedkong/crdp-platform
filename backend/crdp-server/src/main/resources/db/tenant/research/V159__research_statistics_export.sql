-- RS-13：研究统计导出的明细行留痕。导出任务本身复用 job_export；两张表只记录研究侧的项目归属与逐行来源。
-- 默认授权只补「查看研究统计」（9621）与「审批研究导出」（9623）。
-- 「导出研究统计」（9622，research:stats:export）是敏感权限（平台库 V124）：默认不进可分配范围、不向角色补授，
-- 须平台端按租户放开后才能授予角色，与「患者与业务数据导出」同一口径。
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
JOIN (SELECT 9621 AS menu_id UNION ALL SELECT 9623) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
