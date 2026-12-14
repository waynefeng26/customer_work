-- H2 (MySQL MODE) 兼容的测试 DDL — 覆盖 P1 编排 MVP 用到的表

CREATE TABLE IF NOT EXISTS bom_file (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id     VARCHAR(64) NOT NULL,
  file_uuid     VARCHAR(36) NOT NULL,
  purpose       VARCHAR(20) NOT NULL,
  original_name VARCHAR(255) NOT NULL,
  storage_path  VARCHAR(500) NOT NULL,
  size_bytes    BIGINT NOT NULL,
  sha256        CHAR(64) NOT NULL,
  uploaded_by   VARCHAR(64) NOT NULL,
  created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bom_job (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_uuid         VARCHAR(36) NOT NULL,
  tenant_id        VARCHAR(64) NOT NULL,
  owner_id         VARCHAR(64) NOT NULL,
  owner_dept       VARCHAR(64) DEFAULT NULL,
  session_id       VARCHAR(64) DEFAULT NULL,
  customer_code    VARCHAR(64) NOT NULL,
  project_no       VARCHAR(64) DEFAULT NULL,
  bom_type         VARCHAR(8)  NOT NULL DEFAULT 'OEM',
  source_file_id   BIGINT NOT NULL,
  sheet_name       VARCHAR(128) DEFAULT NULL,
  header_row       INT DEFAULT NULL,
  data_start_row   INT DEFAULT NULL,
  column_mapping   CLOB DEFAULT NULL,
  profile_id       BIGINT DEFAULT NULL,
  options          CLOB NOT NULL,
  status           VARCHAR(24) NOT NULL DEFAULT 'CREATED',
  progress         CLOB NOT NULL,
  stats            CLOB NOT NULL,
  ext_job_id       VARCHAR(64) DEFAULT NULL,
  ext_status       VARCHAR(24) DEFAULT NULL,
  ext_result_synced BOOLEAN NOT NULL DEFAULT FALSE,
  prompt_versions  CLOB DEFAULT NULL,
  error_message    CLOB DEFAULT NULL,
  failed_step      VARCHAR(24) DEFAULT NULL,
  error_kind       VARCHAR(16) DEFAULT NULL,
  retry_count      INT NOT NULL DEFAULT 0,
  review_file_id   BIGINT DEFAULT NULL,
  final_file_id    BIGINT DEFAULT NULL,
  created_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bom_task (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id   VARCHAR(64) DEFAULT NULL,
  job_id      BIGINT NOT NULL,
  task_type   VARCHAR(24) NOT NULL,
  step        VARCHAR(24) NOT NULL,
  batch_no    INT DEFAULT NULL,
  payload     CLOB NOT NULL,
  status      VARCHAR(12) NOT NULL DEFAULT 'QUEUED',
  priority    INT NOT NULL DEFAULT 100,
  attempts    INT NOT NULL DEFAULT 0,
  run_after   TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  locked_by   VARCHAR(64) DEFAULT NULL,
  locked_at   TIMESTAMP DEFAULT NULL,
  last_error  CLOB DEFAULT NULL,
  created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bom_match_result (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) DEFAULT NULL,
  job_id           BIGINT NOT NULL,
  ext_row_id       VARCHAR(64) NOT NULL,
  seq              INT NOT NULL,
  material_code    VARCHAR(32) DEFAULT NULL,
  candidate_id     BIGINT DEFAULT NULL,
  source           VARCHAR(16) DEFAULT NULL,
  score            DECIMAL(5,2) DEFAULT NULL,
  major            VARCHAR(4) NOT NULL,
  match_status     TINYINT NOT NULL,
  risk_level       VARCHAR(8) NOT NULL,
  reason_codes     CLOB NOT NULL,
  reason_text      CLOB DEFAULT NULL,
  alt_candidates   CLOB DEFAULT NULL,
  filtered_out     CLOB DEFAULT NULL,
  review_decision  VARCHAR(16) DEFAULT NULL,
  final_material_code VARCHAR(32) DEFAULT NULL,
  reviewer_comment CLOB DEFAULT NULL,
  cust_material_no VARCHAR(128) DEFAULT NULL,
  mpn_a            VARCHAR(255) DEFAULT NULL,
  description      VARCHAR(512) DEFAULT NULL,
  wrapper          VARCHAR(128) DEFAULT NULL,
  mpn_norm         VARCHAR(255) DEFAULT NULL,
  cross_check_status VARCHAR(12) DEFAULT NULL,
  cross_check_detail CLOB DEFAULT NULL
);

CREATE TABLE IF NOT EXISTS bom_column_profile (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) DEFAULT NULL,
  customer_code    VARCHAR(64) NOT NULL,
  profile_name     VARCHAR(128) NOT NULL,
  header_signature CHAR(40) NOT NULL,
  header_row_offset INT DEFAULT NULL,
  mapping          CLOB NOT NULL,
  auto_confirm     BOOLEAN NOT NULL DEFAULT FALSE,
  source           VARCHAR(16) NOT NULL,
  created_by       VARCHAR(64) NOT NULL,
  created_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 其他 P1 未直接使用但 Mapper 扫描可能触及的表
CREATE TABLE IF NOT EXISTS bom_param_extraction (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id VARCHAR(64) DEFAULT NULL,
  job_id BIGINT NOT NULL,
  ext_row_id VARCHAR(64) NOT NULL,
  purpose VARCHAR(12) NOT NULL DEFAULT 'MATCH',
  level4_code VARCHAR(16) DEFAULT NULL,
  l4_confidence DECIMAL(4,3) DEFAULT NULL,
  raw_attrs CLOB DEFAULT NULL,
  norm_attrs CLOB DEFAULT NULL,
  missing_hard CLOB DEFAULT NULL,
  llm_call_id BIGINT DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bom_match_candidate (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id VARCHAR(64) DEFAULT NULL,
  job_id BIGINT NOT NULL,
  ext_row_id VARCHAR(64) NOT NULL,
  material_code VARCHAR(32) DEFAULT NULL,
  source VARCHAR(16) NOT NULL,
  source_detail CLOB DEFAULT NULL,
  base_score DECIMAL(5,2) NOT NULL,
  equiv_group INT DEFAULT NULL,
  attr_diff CLOB DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bom_review (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id VARCHAR(64) DEFAULT NULL,
  job_id BIGINT NOT NULL,
  upload_file_id BIGINT NOT NULL,
  reviewer_id VARCHAR(64) NOT NULL,
  status VARCHAR(12) NOT NULL,
  summary CLOB DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bom_review_line (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id VARCHAR(64) DEFAULT NULL,
  review_id BIGINT NOT NULL,
  result_id BIGINT NOT NULL,
  decision VARCHAR(16) NOT NULL,
  specified_code VARCHAR(32) DEFAULT NULL,
  comment CLOB DEFAULT NULL,
  valid BOOLEAN NOT NULL,
  invalid_reason VARCHAR(128) DEFAULT NULL
);

CREATE TABLE IF NOT EXISTS bom_match_history (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id VARCHAR(64) DEFAULT NULL,
  customer_code VARCHAR(64) NOT NULL,
  rule_type VARCHAR(16) NOT NULL,
  group_abbreviation VARCHAR(64) DEFAULT NULL,
  cust_material_no VARCHAR(128) DEFAULT NULL,
  mpn_norm VARCHAR(255) DEFAULT NULL,
  desc_hash CHAR(40) DEFAULT NULL,
  level4_code VARCHAR(16) DEFAULT NULL,
  material_code VARCHAR(32) NOT NULL,
  decision VARCHAR(16) NOT NULL,
  original_code VARCHAR(32) DEFAULT NULL,
  original_source VARCHAR(16) DEFAULT NULL,
  job_id BIGINT NOT NULL,
  reviewer_id VARCHAR(64) NOT NULL,
  confirmed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  is_valid BOOLEAN NOT NULL DEFAULT TRUE,
  invalid_reason VARCHAR(64) DEFAULT NULL
);

CREATE TABLE IF NOT EXISTS bom_llm_call (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id VARCHAR(64) DEFAULT NULL,
  job_id BIGINT DEFAULT NULL,
  owner_id VARCHAR(64) DEFAULT NULL,
  node VARCHAR(24) NOT NULL,
  model VARCHAR(64) NOT NULL,
  prompt_version VARCHAR(16) NOT NULL,
  batch_size INT DEFAULT NULL,
  input_tokens INT DEFAULT NULL,
  output_tokens INT DEFAULT NULL,
  latency_ms INT DEFAULT NULL,
  attempt TINYINT NOT NULL,
  status VARCHAR(12) NOT NULL,
  request_digest CLOB DEFAULT NULL,
  response_text CLOB DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- V2 配置表
CREATE TABLE IF NOT EXISTS bom_l4_match_profile (
  level4_code VARCHAR(16) PRIMARY KEY,
  enabled TINYINT NOT NULL,
  hard_attrs CLOB NOT NULL,
  soft_attrs CLOB NOT NULL,
  soft_weights CLOB NOT NULL,
  source VARCHAR(8) NOT NULL,
  note CLOB DEFAULT NULL,
  updated_by VARCHAR(64) DEFAULT NULL,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS bom_attr_unit_pair (
  value_attr VARCHAR(64) PRIMARY KEY,
  unit_attr VARCHAR(64) DEFAULT NULL,
  quantity_kind VARCHAR(16) NOT NULL,
  base_unit VARCHAR(8) NOT NULL
);

CREATE TABLE IF NOT EXISTS bom_value_alias (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  attribute_code VARCHAR(64) NOT NULL,
  level4_code VARCHAR(16) DEFAULT NULL,
  alias VARCHAR(128) NOT NULL,
  canonical VARCHAR(128) NOT NULL
);

CREATE TABLE IF NOT EXISTS bom_mpn_suffix_rule (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  manufacturer_code VARCHAR(64) DEFAULT NULL,
  suffix_regex VARCHAR(128) NOT NULL,
  note VARCHAR(255) DEFAULT NULL
);

CREATE TABLE IF NOT EXISTS bom_mfr_alias (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  alias_name VARCHAR(255) NOT NULL,
  canonical_name VARCHAR(255) NOT NULL
);

-- V4 物料归一化参数
CREATE TABLE IF NOT EXISTS material_param_norm (
  material_code VARCHAR(32) NOT NULL,
  level4_code VARCHAR(16) NOT NULL,
  attribute_code VARCHAR(64) NOT NULL,
  norm_text VARCHAR(255) DEFAULT NULL,
  norm_number DECIMAL(30,12) DEFAULT NULL,
  source VARCHAR(12) NOT NULL,
  PRIMARY KEY (material_code, attribute_code)
);

CREATE TABLE IF NOT EXISTS material_master_mirror (
  material_code VARCHAR(32) PRIMARY KEY,
  material_name VARCHAR(255) DEFAULT NULL,
  status VARCHAR(8) NOT NULL,
  level4_code VARCHAR(16) DEFAULT NULL,
  manufacturer_code VARCHAR(64) DEFAULT NULL,
  manufacturer_name VARCHAR(255) DEFAULT NULL,
  refreshed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- V6 物料分类树
CREATE TABLE IF NOT EXISTS bom_material_category (
  level4_code VARCHAR(16) PRIMARY KEY,
  level1_code VARCHAR(4) NOT NULL,
  level1_name VARCHAR(64) NOT NULL,
  level2_code VARCHAR(8) NOT NULL,
  level2_name VARCHAR(64) NOT NULL,
  level3_code VARCHAR(12) NOT NULL,
  level3_name VARCHAR(64) NOT NULL,
  level4_name VARCHAR(128) NOT NULL,
  level4_name_en VARCHAR(128) DEFAULT NULL,
  component_short_name VARCHAR(32) DEFAULT NULL,
  functionality CLOB DEFAULT NULL,
  purpose CLOB DEFAULT NULL,
  working_principle CLOB DEFAULT NULL,
  standard_type VARCHAR(16) DEFAULT NULL,
  preferred VARCHAR(4) DEFAULT NULL,
  synced_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
