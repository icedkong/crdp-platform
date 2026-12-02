ALTER TABLE fu_task
  ADD COLUMN research_enrollment_id BIGINT NULL,
  ADD COLUMN research_project_id BIGINT NULL,
  ADD COLUMN form_version INT NULL,
  ADD CONSTRAINT fk_fu_task_research_enrollment FOREIGN KEY (research_enrollment_id) REFERENCES rs_enrollment(id),
  ADD CONSTRAINT fk_fu_task_research_project FOREIGN KEY (research_project_id) REFERENCES rs_project(id);

CREATE ALGORITHM=MERGE SQL SECURITY INVOKER VIEW fu_legacy_task AS
SELECT * FROM fu_task WHERE research_enrollment_id IS NULL WITH CASCADED CHECK OPTION;
