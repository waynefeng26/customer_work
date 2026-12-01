-- P5 增强层：交叉校验 + MPN 归一化结果存储
ALTER TABLE bom_match_result
    ADD COLUMN mpn_norm           VARCHAR(255) DEFAULT NULL COMMENT 'MPN 归一化结果' AFTER wrapper,
    ADD COLUMN cross_check_status VARCHAR(12) DEFAULT NULL COMMENT 'PASS / WARN / FAIL / SKIPPED' AFTER mpn_norm,
    ADD COLUMN cross_check_detail JSON DEFAULT NULL COMMENT '交叉校验详情' AFTER cross_check_status;

-- 风险分级索引优化
CREATE INDEX idx_result_risk_cross ON bom_match_result (job_id, risk_level, cross_check_status);
