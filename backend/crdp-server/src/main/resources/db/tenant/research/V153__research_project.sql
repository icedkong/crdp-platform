-- 科研模块的迁移目录（V153 起）。规则（ADR 0010）：
--   * 这里只放 rs_* 表、访问视图，以及随访核心表指向 rs_* 的外键和科研菜单的默认授权；
--   * 随访核心表的加列与 fu_legacy_* / rpt_legacy_* 视图在随访目录（followup V148～V151），本目录的脚本排在它们之后；
--   * 全量迁移始终带上本目录：各租户库结构一致，未开通科研的租户只是多出空表；开通时按模块再执行一遍（幂等）。
--
-- RS-03：本院项目和显式成员。建表不代表模块已开通。
CREATE TABLE rs_project (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  code VARCHAR(64) NOT NULL,
  name VARCHAR(128) NOT NULL,
  version INT NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_rs_project_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE rs_project_member (
  project_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  member_role VARCHAR(16) NOT NULL,
  lead_slot BIGINT GENERATED ALWAYS AS (IF(member_role = 'LEAD', project_id, NULL)) STORED,
  PRIMARY KEY (project_id, user_id),
  UNIQUE KEY uk_rs_project_lead (lead_slot),
  KEY idx_rs_member_user (user_id, project_id),
  CONSTRAINT ck_rs_member_role CHECK (member_role IN ('LEAD','MEMBER')),
  CONSTRAINT fk_rs_member_project FOREIGN KEY (project_id) REFERENCES rs_project(id),
  CONSTRAINT fk_rs_member_user FOREIGN KEY (user_id) REFERENCES sys_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT id, 9600 FROM sys_role WHERE built_in = 1 AND code = 'TENANT_ADMIN';
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT id, 9601 FROM sys_role WHERE built_in = 1 AND code = 'TENANT_ADMIN';
-- 成员维护权限：既有开通租户补登操作权限；项目负责人身份仍以本院项目成员表为准
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT id, 9602 FROM sys_role WHERE built_in = 1 AND code = 'TENANT_ADMIN';
