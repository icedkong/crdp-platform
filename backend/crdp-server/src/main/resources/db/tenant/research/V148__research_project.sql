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
