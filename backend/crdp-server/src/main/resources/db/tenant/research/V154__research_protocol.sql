-- RS-05：每份发布版本有独立 id。version 仅用于草稿编辑与发布时的并发控制。
CREATE TABLE rs_protocol (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  project_id BIGINT NOT NULL,
  plan_id BIGINT NOT NULL,
  baseline_code VARCHAR(64) NOT NULL,
  baseline_version INT NOT NULL,
  node_forms JSON NOT NULL COMMENT '采集节点 id 与表单编码、发布版本的快照',
  status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
  version INT NOT NULL DEFAULT 1,
  CONSTRAINT fk_rs_protocol_project FOREIGN KEY (project_id) REFERENCES rs_project(id),
  KEY idx_rs_protocol_list (project_id,status,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT IGNORE INTO sys_role_menu (role_id,menu_id)
SELECT r.id,m.menu_id FROM sys_role r
JOIN (SELECT 9603 AS menu_id UNION ALL SELECT 9604 UNION ALL SELECT 9605) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
