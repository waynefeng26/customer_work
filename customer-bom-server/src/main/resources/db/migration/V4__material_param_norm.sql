-- 物料归一化参数（夜间刷新镜像，P4 建表，P5 自动刷新）
CREATE TABLE material_param_norm (
  material_code  VARCHAR(32) NOT NULL,
  level4_code    VARCHAR(16) NOT NULL,
  attribute_code VARCHAR(64) NOT NULL COMMENT '逻辑属性（单位已并入数值属性）',
  norm_text      VARCHAR(255) DEFAULT NULL,
  norm_number    DECIMAL(30,12) DEFAULT NULL COMMENT '换算到基准单位后的数值',
  source         VARCHAR(12) NOT NULL COMMENT 'ATTR / DESC_PARSE / LLM_BACKFILL',
  PRIMARY KEY (material_code, attribute_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料归一化参数（夜间刷新镜像）';

CREATE INDEX idx_param_l4_attr_text ON material_param_norm (level4_code, attribute_code, norm_text);
CREATE INDEX idx_param_l4_attr_num  ON material_param_norm (level4_code, attribute_code, norm_number);

-- 物料主数据镜像（候选查询需要状态筛选 + 部门前缀）
CREATE TABLE material_master_mirror (
  material_code     VARCHAR(32) PRIMARY KEY,
  material_name     VARCHAR(255) DEFAULT NULL,
  status            VARCHAR(8) NOT NULL COMMENT 'AP / CA / NA / YF / ...',
  level4_code       VARCHAR(16) DEFAULT NULL,
  manufacturer_code VARCHAR(64) DEFAULT NULL,
  manufacturer_name VARCHAR(255) DEFAULT NULL,
  refreshed_at      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料主数据镜像（夜间刷新，候选查询筛选用）';

CREATE INDEX idx_master_status ON material_master_mirror (status, material_code);
CREATE INDEX idx_master_l4 ON material_master_mirror (level4_code);
