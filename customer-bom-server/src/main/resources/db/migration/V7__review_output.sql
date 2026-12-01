-- P6 审核与输出：bom_match_result 增加审核备注列
ALTER TABLE bom_match_result
    ADD COLUMN reviewer_comment TEXT DEFAULT NULL COMMENT '审核备注' AFTER final_material_code;
