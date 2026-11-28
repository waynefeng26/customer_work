-- ============================================================
-- BOM Agent 核心业务表（MySQL 8.0）
-- 编排器架构：只包含 Agent 自有表，不含文件解析/行整理/匹配键/物料镜像
-- 约定：除 L4 配置表（见 V2）外，所有业务表一律带 tenant_id（租户行级过滤依赖该列）
-- ============================================================

-- 上传文件元数据
CREATE TABLE bom_file (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id     VARCHAR(64) NOT NULL COMMENT '租户标识',
  file_uuid     VARCHAR(36) NOT NULL,
  purpose       VARCHAR(20) NOT NULL COMMENT 'SOURCE / REVIEW_EXPORT / REVIEW_UPLOAD / FINAL_EXPORT',
  original_name VARCHAR(255) NOT NULL,
  storage_path  VARCHAR(500) NOT NULL,
  size_bytes    BIGINT NOT NULL,
  sha256        CHAR(64) NOT NULL,
  uploaded_by   VARCHAR(64) NOT NULL,
  created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_file_uuid (file_uuid),
  INDEX idx_file_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='上传文件元数据';

-- Agent 转换任务
CREATE TABLE bom_job (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_uuid         VARCHAR(36) NOT NULL,
  tenant_id        VARCHAR(64) NOT NULL COMMENT '租户标识',
  owner_id         VARCHAR(64) NOT NULL COMMENT '用户工号',
  owner_dept       VARCHAR(64) DEFAULT NULL,
  customer_code    VARCHAR(64) NOT NULL,
  project_no       VARCHAR(64) DEFAULT NULL,
  bom_type         VARCHAR(8)  NOT NULL DEFAULT 'OEM' COMMENT 'OEM / ODM',
  source_file_id   BIGINT NOT NULL,
  sheet_name       VARCHAR(128) DEFAULT NULL,
  header_row       INT DEFAULT NULL,
  data_start_row   INT DEFAULT NULL,
  column_mapping   JSON DEFAULT NULL COMMENT '确认后的映射',
  profile_id       BIGINT DEFAULT NULL COMMENT '采用的列映射模板 ID',
  options          JSON NOT NULL COMMENT '转换参数',
  status           VARCHAR(24) NOT NULL DEFAULT 'CREATED',
  progress         JSON NOT NULL COMMENT '当前步骤/批次/命中数',
  stats            JSON NOT NULL COMMENT '各级命中/风险分布',
  ext_job_id       VARCHAR(64) DEFAULT NULL COMMENT '现有 BOM 匹配服务的 jobId',
  ext_status       VARCHAR(24) DEFAULT NULL COMMENT '现有服务的任务状态',
  ext_result_synced TINYINT(1) NOT NULL DEFAULT 0 COMMENT '现有服务结果是否已同步',
  prompt_versions  JSON DEFAULT NULL COMMENT 'LLM 节点版本与模型',
  error_message    TEXT DEFAULT NULL,
  review_file_id   BIGINT DEFAULT NULL,
  final_file_id    BIGINT DEFAULT NULL,
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_job_uuid (job_uuid),
  INDEX idx_job_tenant_owner (tenant_id, owner_id, created_at DESC),
  INDEX idx_job_tenant_status (tenant_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Agent 转换任务';

-- 任务队列
CREATE TABLE bom_task (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id   VARCHAR(64) NOT NULL COMMENT '租户标识',
  job_id      BIGINT NOT NULL,
  task_type   VARCHAR(24) NOT NULL COMMENT 'STEP / LLM_BATCH / EXT_POLL',
  step        VARCHAR(24) NOT NULL COMMENT '对应状态机步骤',
  batch_no    INT DEFAULT NULL,
  payload     JSON NOT NULL,
  status      VARCHAR(12) NOT NULL DEFAULT 'QUEUED' COMMENT 'QUEUED / RUNNING / DONE / FAILED',
  priority    INT NOT NULL DEFAULT 100,
  attempts    INT NOT NULL DEFAULT 0,
  run_after   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  locked_by   VARCHAR(64) DEFAULT NULL,
  locked_at   DATETIME(3) DEFAULT NULL,
  last_error  TEXT DEFAULT NULL,
  created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  INDEX idx_task_poll (status, run_after, priority, id),
  INDEX idx_task_job (job_id, task_type, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='任务队列（短期，定期清理）';

-- L4 判定与参数抽取结果
CREATE TABLE bom_param_extraction (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) NOT NULL COMMENT '租户标识',
  job_id           BIGINT NOT NULL,
  ext_row_id       VARCHAR(64) NOT NULL COMMENT '现有服务中未匹配行的标识',
  purpose          VARCHAR(12) NOT NULL DEFAULT 'MATCH' COMMENT 'MATCH / CROSS_CHECK',
  level4_code      VARCHAR(16) DEFAULT NULL,
  l4_confidence    DECIMAL(4,3) DEFAULT NULL,
  raw_attrs        JSON DEFAULT NULL COMMENT 'LLM 原始输出',
  norm_attrs       JSON DEFAULT NULL COMMENT '归一化后的属性',
  missing_hard     JSON DEFAULT NULL COMMENT '缺失的硬约束属性数组',
  llm_call_id      BIGINT DEFAULT NULL,
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_param_row_purpose (job_id, ext_row_id, purpose)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='L4 判定与参数抽取结果';

-- Agent 增强候选（Level 0 历史 / Level 4 参数匹配产出）
CREATE TABLE bom_match_candidate (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) NOT NULL COMMENT '租户标识',
  job_id           BIGINT NOT NULL,
  ext_row_id       VARCHAR(64) NOT NULL COMMENT '现有服务中行的标识',
  material_code    VARCHAR(32) DEFAULT NULL,
  source           VARCHAR(16) NOT NULL COMMENT 'HISTORY / PARAM / KEYWORD',
  source_detail    JSON DEFAULT NULL COMMENT '命中依据',
  base_score       DECIMAL(5,2) NOT NULL COMMENT '0~100',
  equiv_group      INT DEFAULT NULL,
  attr_diff        JSON DEFAULT NULL COMMENT '参数匹配：逐属性对照',
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  INDEX idx_cand_job_row (job_id, ext_row_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Agent 增强候选（L0/L4 产出）';

-- 结果行（Agent 增强后的综合结果）
CREATE TABLE bom_match_result (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) NOT NULL COMMENT '租户标识',
  job_id           BIGINT NOT NULL,
  ext_row_id       VARCHAR(64) NOT NULL COMMENT '现有服务中行的标识',
  seq              INT NOT NULL COMMENT '同一行的第几个结果',
  material_code    VARCHAR(32) DEFAULT NULL,
  candidate_id     BIGINT DEFAULT NULL,
  source           VARCHAR(16) DEFAULT NULL,
  score            DECIMAL(5,2) DEFAULT NULL,
  major            VARCHAR(4) NOT NULL COMMENT 'MAIN / ALT',
  match_status     TINYINT NOT NULL COMMENT '0 未匹配 / 1 已匹配',
  risk_level       VARCHAR(8) NOT NULL COMMENT 'GREEN / YELLOW / ORANGE / RED / GRAY',
  reason_codes     JSON NOT NULL COMMENT '原因代码数组',
  reason_text      TEXT DEFAULT NULL,
  alt_candidates   JSON DEFAULT NULL,
  filtered_out     JSON DEFAULT NULL,
  review_decision  VARCHAR(16) DEFAULT NULL,
  final_material_code VARCHAR(32) DEFAULT NULL,
  UNIQUE KEY uk_result_row_seq (job_id, ext_row_id, seq),
  INDEX idx_result_job_risk (job_id, risk_level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='Agent 增强结果行';

-- 审核提交
CREATE TABLE bom_review (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id      VARCHAR(64) NOT NULL COMMENT '租户标识',
  job_id         BIGINT NOT NULL,
  upload_file_id BIGINT NOT NULL,
  reviewer_id    VARCHAR(64) NOT NULL,
  status         VARCHAR(12) NOT NULL COMMENT 'PROCESSING / ACCEPTED / PARTIAL / REJECTED',
  summary        JSON DEFAULT NULL,
  created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  INDEX idx_review_job (job_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='审核提交';

CREATE TABLE bom_review_line (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id      VARCHAR(64) NOT NULL COMMENT '租户标识',
  review_id      BIGINT NOT NULL,
  result_id      BIGINT NOT NULL,
  decision       VARCHAR(16) NOT NULL COMMENT 'CONFIRM / PICK_2 / PICK_3 / SPECIFY / REJECT / NONE',
  specified_code VARCHAR(32) DEFAULT NULL,
  comment        TEXT DEFAULT NULL,
  valid          TINYINT(1) NOT NULL,
  invalid_reason VARCHAR(128) DEFAULT NULL,
  INDEX idx_review_line_review (review_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='审核逐行结论';

-- 历史沉淀（第 0 级使用）
CREATE TABLE bom_match_history (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) NOT NULL,
  customer_code    VARCHAR(64) NOT NULL,
  rule_type        VARCHAR(16) NOT NULL COMMENT 'default / special',
  group_abbreviation VARCHAR(64) DEFAULT NULL,
  cust_material_no VARCHAR(128) DEFAULT NULL,
  mpn_norm         VARCHAR(255) DEFAULT NULL,
  desc_hash        CHAR(40) DEFAULT NULL,
  level4_code      VARCHAR(16) DEFAULT NULL,
  material_code    VARCHAR(32) NOT NULL,
  decision         VARCHAR(16) NOT NULL COMMENT 'CONFIRM / PICK / SPECIFY',
  original_code    VARCHAR(32) DEFAULT NULL,
  original_source  VARCHAR(16) DEFAULT NULL,
  job_id           BIGINT NOT NULL,
  reviewer_id      VARCHAR(64) NOT NULL,
  confirmed_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  is_valid         TINYINT(1) NOT NULL DEFAULT 1,
  invalid_reason   VARCHAR(64) DEFAULT NULL,
  INDEX idx_history_cust_no (customer_code, cust_material_no),
  INDEX idx_history_cust_mpn (customer_code, mpn_norm),
  INDEX idx_history_group (group_abbreviation, cust_material_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='审核确认沉淀，第 0 级使用';

-- 客户列映射模板
CREATE TABLE bom_column_profile (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) NOT NULL,
  customer_code    VARCHAR(64) NOT NULL,
  profile_name     VARCHAR(128) NOT NULL,
  header_signature CHAR(40) NOT NULL,
  header_row_offset INT DEFAULT NULL,
  mapping          JSON NOT NULL,
  auto_confirm     TINYINT(1) NOT NULL DEFAULT 0,
  source           VARCHAR(16) NOT NULL COMMENT 'AGENT / IMPORTED_FROM_BM',
  created_by       VARCHAR(64) NOT NULL,
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_profile_cust_sig (customer_code, header_signature)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='客户列映射模板';

-- LLM 调用记录
CREATE TABLE bom_llm_call (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id       VARCHAR(64) NOT NULL COMMENT '租户标识',
  job_id          BIGINT DEFAULT NULL,
  owner_id        VARCHAR(64) DEFAULT NULL,
  node            VARCHAR(24) NOT NULL COMMENT 'COLUMN_MAPPING / L4_PARAM / EXPLAIN',
  model           VARCHAR(64) NOT NULL,
  prompt_version  VARCHAR(16) NOT NULL,
  batch_size      INT DEFAULT NULL,
  input_tokens    INT DEFAULT NULL,
  output_tokens   INT DEFAULT NULL,
  latency_ms      INT DEFAULT NULL,
  attempt         TINYINT NOT NULL,
  status          VARCHAR(12) NOT NULL COMMENT 'OK / SCHEMA_ERROR / TIMEOUT / API_ERROR',
  request_digest  JSON DEFAULT NULL,
  response_text   TEXT DEFAULT NULL,
  created_at      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  INDEX idx_llm_owner (owner_id, created_at),
  INDEX idx_llm_job (job_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='LLM 调用记录与计量';
