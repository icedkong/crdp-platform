CREATE TABLE rs_import_job (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 project_id BIGINT NOT NULL,
 created_by BIGINT NOT NULL,
 status VARCHAR(16) NOT NULL,
 version INT NOT NULL DEFAULT 1,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 FOREIGN KEY(project_id) REFERENCES rs_project(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE rs_import_row (
 job_id BIGINT NOT NULL,
 row_no INT NOT NULL,
 patient_id BIGINT NULL,
 enrollment_id BIGINT NULL,
 node_id BIGINT NULL,
 visit_date DATE NULL,
 answers JSON NULL,
 issue VARCHAR(40) NULL,
 record_id BIGINT NULL,
 PRIMARY KEY(job_id,row_no),
 UNIQUE KEY uk_rs_import_record(record_id),
 FOREIGN KEY(job_id) REFERENCES rs_import_job(id),
 FOREIGN KEY(enrollment_id) REFERENCES rs_enrollment(id),
 FOREIGN KEY(record_id) REFERENCES fu_record(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE rs_contact_log (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 patient_id BIGINT NOT NULL,
 enrollment_id BIGINT NOT NULL,
 task_id BIGINT NULL,
 method VARCHAR(16) NOT NULL,
 result VARCHAR(16) NOT NULL,
 contact_time DATETIME(3) NOT NULL,
 next_contact_time DATETIME(3) NULL,
 note VARCHAR(2000) NULL,
 version INT NOT NULL DEFAULT 0,
 deleted BOOLEAN NOT NULL DEFAULT FALSE,
 created_by BIGINT NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 KEY idx_rs_contact_history (enrollment_id,deleted,contact_time,id),
 KEY idx_rs_contact_task(task_id,deleted),
 FOREIGN KEY(enrollment_id) REFERENCES rs_enrollment(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT IGNORE INTO sys_role_menu(role_id,menu_id)
SELECT r.id,m.menu_id FROM sys_role r
JOIN (SELECT 9618 AS menu_id UNION ALL SELECT 9619 UNION ALL SELECT 9620) m
WHERE r.built_in=1 AND r.code='TENANT_ADMIN';
