-- P3 Level 0 历史确认复用：bom_match_result 冗余客户侧字段
-- ASSEMBLING 阶段从 EarlyBomRow 填充，供历史沉淀提取匹配键
ALTER TABLE bom_match_result ADD COLUMN cust_material_no VARCHAR(128) DEFAULT NULL COMMENT '客户物料编码（冗余）';
ALTER TABLE bom_match_result ADD COLUMN mpn_a VARCHAR(255) DEFAULT NULL COMMENT '客户MPN（冗余）';
ALTER TABLE bom_match_result ADD COLUMN description VARCHAR(512) DEFAULT NULL COMMENT '描述/规格（冗余）';
ALTER TABLE bom_match_result ADD COLUMN wrapper VARCHAR(128) DEFAULT NULL COMMENT '封装（冗余）';
CREATE INDEX idx_result_cust_no ON bom_match_result (job_id, cust_material_no);

-- bom_match_history 补充 desc_hash 条件索引（Level 0 第 3 级匹配键）
CREATE INDEX idx_history_desc ON bom_match_history (customer_code, desc_hash);
