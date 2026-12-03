CREATE TABLE rs_baseline_section (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  enrollment_id BIGINT NOT NULL,
  category_key VARCHAR(32) NOT NULL,
  data JSON NOT NULL,
  saved_data JSON NULL,
  version INT NOT NULL DEFAULT 1,
  has_draft BOOLEAN NOT NULL,
  updated_by BIGINT NOT NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_rs_baseline_section (enrollment_id, category_key),
  FOREIGN KEY (enrollment_id) REFERENCES rs_enrollment(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE rs_baseline_lock (
  enrollment_id BIGINT PRIMARY KEY,
  locked BOOLEAN NOT NULL,
  reason VARCHAR(255) NULL,
  operator_id BIGINT NOT NULL,
  changed_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  FOREIGN KEY (enrollment_id) REFERENCES rs_enrollment(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT IGNORE INTO sys_role_menu(role_id,menu_id)
SELECT r.id,m.menu_id FROM sys_role r
JOIN (SELECT 9609 AS menu_id UNION ALL SELECT 9610 UNION ALL SELECT 9611) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
