-- 保留原通知入口，同时标记需要研究授权的任务通知。
ALTER TABLE ntf_message
 ADD COLUMN research_task_id BIGINT NULL,
 ADD KEY idx_ntf_message_research_task (research_task_id);
ALTER TABLE ntf_send_log
 ADD COLUMN research_task_id BIGINT NULL,
 ADD KEY idx_ntf_send_research_task (research_task_id);
