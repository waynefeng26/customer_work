-- ============================================================
-- BOM Agent L4 配置表（MySQL 8.0）
-- 不参与租户过滤（已加入 BomTenantProperties.ignoredTables）
-- 不含物料镜像表（确定性匹配委托现有服务）
-- ============================================================

CREATE TABLE bom_l4_match_profile (
  level4_code    VARCHAR(16) PRIMARY KEY,
  enabled        TINYINT(1) NOT NULL,
  hard_attrs     JSON NOT NULL COMMENT '硬约束属性代码数组',
  soft_attrs     JSON NOT NULL COMMENT '软约束属性代码数组',
  soft_weights   JSON NOT NULL COMMENT '软约束权重映射',
  source         VARCHAR(8) NOT NULL COMMENT 'AUTO / MANUAL',
  note           TEXT DEFAULT NULL,
  updated_by     VARCHAR(64) DEFAULT NULL,
  updated_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='L4 参数匹配策略';

CREATE TABLE bom_l4_hint (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  hint_type      VARCHAR(12) NOT NULL COMMENT 'PREFIX / KEYWORD',
  pattern        VARCHAR(128) NOT NULL,
  level4_codes   JSON NOT NULL,
  priority       INT NOT NULL DEFAULT 100
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='位号前缀/关键词到 L4 候选映射';

CREATE TABLE bom_attr_unit_pair (
  value_attr     VARCHAR(64) PRIMARY KEY,
  unit_attr      VARCHAR(64) DEFAULT NULL,
  quantity_kind  VARCHAR(16) NOT NULL,
  base_unit      VARCHAR(8) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='数值属性与单位属性配对';

CREATE TABLE bom_value_alias (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  attribute_code VARCHAR(64) NOT NULL,
  level4_code    VARCHAR(16) DEFAULT NULL,
  alias          VARCHAR(128) NOT NULL,
  canonical      VARCHAR(128) NOT NULL,
  UNIQUE KEY uk_alias (attribute_code, level4_code, alias)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='属性取值别名';

CREATE TABLE bom_mpn_suffix_rule (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  manufacturer_code VARCHAR(64) DEFAULT NULL,
  suffix_regex      VARCHAR(128) NOT NULL,
  note              VARCHAR(255) DEFAULT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='MPN 包装/后缀规则';

CREATE TABLE bom_mfr_alias (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  alias_name      VARCHAR(255) NOT NULL,
  canonical_name  VARCHAR(255) NOT NULL,
  UNIQUE KEY uk_mfr_alias (alias_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='制造商名称别名映射';
