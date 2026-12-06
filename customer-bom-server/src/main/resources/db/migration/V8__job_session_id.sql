-- V8: bom_job 添加 session_id 字段，关联智能体工作台的会话 ID。
-- 平台化改造后，BOM 任务从智能体对话中发起，session_id 是对话 → 任务的桥梁。
ALTER TABLE bom_job
    ADD COLUMN session_id VARCHAR(64) NULL COMMENT '智能体工作台会话 ID'
    AFTER owner_dept;

CREATE INDEX idx_bom_job_session ON bom_job (session_id);
