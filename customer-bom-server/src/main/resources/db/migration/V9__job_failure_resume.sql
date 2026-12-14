-- V9: bom_job 记录失败位置，支持失败后从原步骤续跑。
-- failed_step：失败时所处的步骤（PARSING / MATCHING_DET / MATCHING_PARAM / ASSEMBLING），续跑时据此恢复入口状态。
-- error_kind ：RETRYABLE（网络/授权/超时等可直接重试）/ NEEDS_FIX（需先修数据或配置）/ FATAL（不可续跑）。
-- retry_count：已从失败态续跑的次数，防止智能体无限重试。
ALTER TABLE bom_job
    ADD COLUMN failed_step VARCHAR(24) NULL COMMENT '失败所处步骤' AFTER error_message;
ALTER TABLE bom_job
    ADD COLUMN error_kind VARCHAR(16) NULL COMMENT '失败类型 RETRYABLE/NEEDS_FIX/FATAL' AFTER failed_step;
ALTER TABLE bom_job
    ADD COLUMN retry_count INT NOT NULL DEFAULT 0 COMMENT '失败后续跑次数' AFTER error_kind;

-- 回填：旧版本匹配失败的任务（只有确定性匹配会落 FAILED）补上失败位置，使其可直接续跑。
UPDATE bom_job
   SET failed_step = 'MATCHING_DET', error_kind = 'RETRYABLE'
 WHERE status = 'FAILED' AND failed_step IS NULL AND column_mapping IS NOT NULL
   AND (error_message LIKE '确定性匹配%' OR error_message LIKE '匹配服务%' OR error_message LIKE '匹配完成但%');
