-- 物料四级分类树（ETL 同步自 PG material_classification）
CREATE TABLE bom_material_category (
  level4_code       VARCHAR(16) PRIMARY KEY COMMENT 'L4 编码（唯一键）',
  level1_code       VARCHAR(4)  NOT NULL COMMENT 'L1 大类编码',
  level1_name       VARCHAR(64) NOT NULL COMMENT 'L1 大类名称',
  level2_code       VARCHAR(8)  NOT NULL COMMENT 'L2 编码',
  level2_name       VARCHAR(64) NOT NULL COMMENT 'L2 名称',
  level3_code       VARCHAR(12) NOT NULL COMMENT 'L3 编码',
  level3_name       VARCHAR(64) NOT NULL COMMENT 'L3 名称',
  level4_name       VARCHAR(128) NOT NULL COMMENT 'L4 名称',
  level4_name_en    VARCHAR(128) DEFAULT NULL COMMENT 'L4 英文名',
  component_short_name VARCHAR(32) DEFAULT NULL COMMENT '简称（如 RES, CAP）',
  functionality     TEXT DEFAULT NULL COMMENT '功能描述',
  purpose           TEXT DEFAULT NULL COMMENT '用途',
  working_principle TEXT DEFAULT NULL COMMENT '工作原理',
  standard_type     VARCHAR(16) DEFAULT NULL COMMENT '标准件/非标准件',
  preferred         VARCHAR(4)  DEFAULT NULL COMMENT '是否涉及优选',
  synced_at         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '同步时间',
  INDEX idx_category_l1 (level1_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料四级分类树（ETL 同步自 PG material_classification）';

-- 废弃 bom_l4_hint 表（分类树完全取代 Hint 功能）
DROP TABLE IF EXISTS bom_l4_hint;
