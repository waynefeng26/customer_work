-- ============================================================
-- BOM Agent 表字段中文注释补全脚本（MySQL 8.0）
--
-- 用途：为 customer-bom-server 全部 19 张表的字段补充/统一中文 COMMENT，
--       与实体类（domain/entity/*DO.java）字段注释保持一致。
-- 特点：
--   1. 只修改 COMMENT，不改变列类型、可空性、默认值、索引、主键（定义取自 V1~V7 迁移叠加后的最终结构）。
--   2. 可重复执行（幂等）。
--   3. 表级注释在 V1~V7 中已存在，本脚本不重复处理。
--   4. 本脚本不在 db/migration 目录下，Flyway 不会自动执行，请手工执行。
-- 执行前建议：先用 SHOW CREATE TABLE <表名> 核对线上实际列定义与下方一致；
--             MODIFY COLUMN 必须写全列定义，若线上列类型与此处不同，会被改成此处的定义。
-- 执行前请先切换到目标库：USE customer_bom;
-- ============================================================


-- ------------------------------------------------------------
-- 1. bom_file 上传文件元数据
-- ------------------------------------------------------------
ALTER TABLE bom_file
  MODIFY COLUMN id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id     VARCHAR(64)  NOT NULL COMMENT '租户标识',
  MODIFY COLUMN file_uuid     VARCHAR(36)  NOT NULL COMMENT '文件唯一标识（UUID，对外使用）',
  MODIFY COLUMN purpose       VARCHAR(20)  NOT NULL COMMENT '文件用途：SOURCE 原始BOM / REVIEW_EXPORT 审核工作簿导出 / REVIEW_UPLOAD 审核工作簿回传 / FINAL_EXPORT 最终BOM导出',
  MODIFY COLUMN original_name VARCHAR(255) NOT NULL COMMENT '原始文件名',
  MODIFY COLUMN storage_path  VARCHAR(500) NOT NULL COMMENT '对象存储路径',
  MODIFY COLUMN size_bytes    BIGINT       NOT NULL COMMENT '文件大小（字节）',
  MODIFY COLUMN sha256        CHAR(64)     NOT NULL COMMENT '文件内容SHA-256摘要（64位十六进制）',
  MODIFY COLUMN uploaded_by   VARCHAR(64)  NOT NULL COMMENT '上传人工号',
  MODIFY COLUMN created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间';


-- ------------------------------------------------------------
-- 2. bom_job Agent 转换任务
-- ------------------------------------------------------------
ALTER TABLE bom_job
  MODIFY COLUMN id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN job_uuid          VARCHAR(36)  NOT NULL COMMENT '任务唯一标识（UUID，对外使用）',
  MODIFY COLUMN tenant_id         VARCHAR(64)  NOT NULL COMMENT '租户标识',
  MODIFY COLUMN owner_id          VARCHAR(64)  NOT NULL COMMENT '任务发起人工号',
  MODIFY COLUMN owner_dept        VARCHAR(64)  DEFAULT NULL COMMENT '任务发起人所属部门',
  MODIFY COLUMN customer_code     VARCHAR(64)  NOT NULL COMMENT '客户编码',
  MODIFY COLUMN project_no        VARCHAR(64)  DEFAULT NULL COMMENT '项目号',
  MODIFY COLUMN bom_type          VARCHAR(8)   NOT NULL DEFAULT 'OEM' COMMENT 'BOM类型：OEM / ODM',
  MODIFY COLUMN source_file_id    BIGINT       NOT NULL COMMENT '源文件ID（关联 bom_file.id）',
  MODIFY COLUMN sheet_name        VARCHAR(128) DEFAULT NULL COMMENT '源文件中用于转换的Sheet名称',
  MODIFY COLUMN header_row        INT          DEFAULT NULL COMMENT '表头所在行号',
  MODIFY COLUMN data_start_row    INT          DEFAULT NULL COMMENT '数据起始行号',
  MODIFY COLUMN column_mapping    JSON         DEFAULT NULL COMMENT '用户确认后的列映射（JSON）',
  MODIFY COLUMN profile_id        BIGINT       DEFAULT NULL COMMENT '采用的列映射模板ID（关联 bom_column_profile.id）',
  MODIFY COLUMN options           JSON         NOT NULL COMMENT '转换参数（JSON）',
  MODIFY COLUMN status            VARCHAR(24)  NOT NULL DEFAULT 'CREATED' COMMENT '任务状态：CREATED 已创建 / PARSING 解析中 / MAPPING 列映射中 / MAPPING_PENDING 待确认列映射 / MATCHING_DET 确定性匹配中 / MATCHING_PARAM 参数匹配中 / ADJUDICATING 裁决中 / ASSEMBLING 结果组装中 / HISTORY_DET 历史匹配中 / CROSS_CHECK 交叉校验中 / RISK_GRADING 风险分级中 / REVIEW_READY 待审核 / REVIEW_PROCESSING 审核处理中 / COMPLETED 已完成 / FAILED 失败 / CANCELLED 已取消',
  MODIFY COLUMN progress          JSON         NOT NULL COMMENT '执行进度（JSON：当前步骤/批次/命中数）',
  MODIFY COLUMN stats             JSON         NOT NULL COMMENT '统计信息（JSON：各级命中数/风险等级分布）',
  MODIFY COLUMN ext_job_id        VARCHAR(64)  DEFAULT NULL COMMENT '现有BOM匹配服务的任务ID',
  MODIFY COLUMN ext_status        VARCHAR(24)  DEFAULT NULL COMMENT '现有BOM匹配服务的任务状态',
  MODIFY COLUMN ext_result_synced TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '现有BOM匹配服务结果是否已同步：0 否 / 1 是',
  MODIFY COLUMN prompt_versions   JSON         DEFAULT NULL COMMENT 'LLM各节点使用的提示词版本与模型（JSON）',
  MODIFY COLUMN error_message     TEXT         DEFAULT NULL COMMENT '失败原因',
  MODIFY COLUMN review_file_id    BIGINT       DEFAULT NULL COMMENT '审核工作簿文件ID（关联 bom_file.id）',
  MODIFY COLUMN final_file_id     BIGINT       DEFAULT NULL COMMENT '最终BOM文件ID（关联 bom_file.id）',
  MODIFY COLUMN created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  MODIFY COLUMN updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间';


-- ------------------------------------------------------------
-- 3. bom_task 任务队列
-- ------------------------------------------------------------
ALTER TABLE bom_task
  MODIFY COLUMN id          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id   VARCHAR(64) NOT NULL COMMENT '租户标识',
  MODIFY COLUMN job_id      BIGINT      NOT NULL COMMENT '所属转换任务ID（关联 bom_job.id）',
  MODIFY COLUMN task_type   VARCHAR(24) NOT NULL COMMENT '队列任务类型：STEP 状态机步骤 / LLM_BATCH LLM批次 / EXT_POLL 外部服务轮询',
  MODIFY COLUMN step        VARCHAR(24) NOT NULL COMMENT '对应的状态机步骤（取值同 bom_job.status）',
  MODIFY COLUMN batch_no    INT         DEFAULT NULL COMMENT '批次号（LLM_BATCH任务使用）',
  MODIFY COLUMN payload     JSON        NOT NULL COMMENT '任务载荷（JSON）',
  MODIFY COLUMN status      VARCHAR(12) NOT NULL DEFAULT 'QUEUED' COMMENT '队列任务状态：QUEUED 排队中 / RUNNING 执行中 / DONE 已完成 / FAILED 已失败',
  MODIFY COLUMN priority    INT         NOT NULL DEFAULT 100 COMMENT '优先级，数值越小越先执行',
  MODIFY COLUMN attempts    INT         NOT NULL DEFAULT 0 COMMENT '已尝试执行次数',
  MODIFY COLUMN run_after   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '最早可执行时间（用于延迟重试）',
  MODIFY COLUMN locked_by   VARCHAR(64) DEFAULT NULL COMMENT '领取该任务的worker标识',
  MODIFY COLUMN locked_at   DATETIME(3) DEFAULT NULL COMMENT '领取（加锁）时间，超时未完成会被回收',
  MODIFY COLUMN last_error  TEXT        DEFAULT NULL COMMENT '最近一次执行失败的错误信息',
  MODIFY COLUMN created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间';


-- ------------------------------------------------------------
-- 4. bom_param_extraction L4判定与参数抽取结果
-- ------------------------------------------------------------
ALTER TABLE bom_param_extraction
  MODIFY COLUMN id            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id     VARCHAR(64)   NOT NULL COMMENT '租户标识',
  MODIFY COLUMN job_id        BIGINT        NOT NULL COMMENT '所属转换任务ID（关联 bom_job.id）',
  MODIFY COLUMN ext_row_id    VARCHAR(64)   NOT NULL COMMENT '现有服务中行的标识',
  MODIFY COLUMN purpose       VARCHAR(12)   NOT NULL DEFAULT 'MATCH' COMMENT '抽取用途：MATCH 参数匹配 / CROSS_CHECK 交叉校验',
  MODIFY COLUMN level4_code   VARCHAR(16)   DEFAULT NULL COMMENT '判定的L4分类编码',
  MODIFY COLUMN l4_confidence DECIMAL(4,3)  DEFAULT NULL COMMENT 'L4判定置信度（0~1）',
  MODIFY COLUMN raw_attrs     JSON          DEFAULT NULL COMMENT 'LLM原始输出的属性（JSON）',
  MODIFY COLUMN norm_attrs    JSON          DEFAULT NULL COMMENT '归一化后的属性（JSON）',
  MODIFY COLUMN missing_hard  JSON          DEFAULT NULL COMMENT '缺失的硬约束属性代码数组（JSON）',
  MODIFY COLUMN llm_call_id   BIGINT        DEFAULT NULL COMMENT '对应的LLM调用记录ID（关联 bom_llm_call.id）',
  MODIFY COLUMN created_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间';


-- ------------------------------------------------------------
-- 5. bom_match_candidate Agent增强候选
-- ------------------------------------------------------------
ALTER TABLE bom_match_candidate
  MODIFY COLUMN id            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id     VARCHAR(64)   NOT NULL COMMENT '租户标识',
  MODIFY COLUMN job_id        BIGINT        NOT NULL COMMENT '所属转换任务ID（关联 bom_job.id）',
  MODIFY COLUMN ext_row_id    VARCHAR(64)   NOT NULL COMMENT '现有服务中行的标识',
  MODIFY COLUMN material_code VARCHAR(32)   DEFAULT NULL COMMENT '候选物料编码',
  MODIFY COLUMN source        VARCHAR(16)   NOT NULL COMMENT '候选来源：HISTORY 历史 / PARAM 参数匹配 / KEYWORD 关键词',
  MODIFY COLUMN source_detail JSON          DEFAULT NULL COMMENT '命中依据详情（JSON）',
  MODIFY COLUMN base_score    DECIMAL(5,2)  NOT NULL COMMENT '基础得分（0~100）',
  MODIFY COLUMN equiv_group   INT           DEFAULT NULL COMMENT '等价组编号（参数签名相同的候选归为同组，1起，按最高分降序）',
  MODIFY COLUMN attr_diff     JSON          DEFAULT NULL COMMENT '参数匹配逐属性对照（JSON）',
  MODIFY COLUMN created_at    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间';


-- ------------------------------------------------------------
-- 6. bom_match_result Agent增强结果行（含 V3/V5/V7 追加列）
-- ------------------------------------------------------------
ALTER TABLE bom_match_result
  MODIFY COLUMN id                  BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id           VARCHAR(64)   NOT NULL COMMENT '租户标识',
  MODIFY COLUMN job_id              BIGINT        NOT NULL COMMENT '所属转换任务ID（关联 bom_job.id）',
  MODIFY COLUMN ext_row_id          VARCHAR(64)   NOT NULL COMMENT '现有服务中行的标识',
  MODIFY COLUMN seq                 INT           NOT NULL COMMENT '同一行的第几个结果（1为主料，其后为替料）',
  MODIFY COLUMN material_code       VARCHAR(32)   DEFAULT NULL COMMENT '匹配到的物料编码',
  MODIFY COLUMN candidate_id        BIGINT        DEFAULT NULL COMMENT '来源候选ID（关联 bom_match_candidate.id，现有服务返回的结果为空）',
  MODIFY COLUMN source              VARCHAR(16)   DEFAULT NULL COMMENT '匹配来源：HISTORY 历史 / MAPPING 编码映射 / MPN / MPN_EU / AVL / MPN_NORM / PARAM 参数匹配 / MPN_PREFIX / AVL_UNRESOLVED / KEYWORD 关键词',
  MODIFY COLUMN score               DECIMAL(5,2)  DEFAULT NULL COMMENT '匹配得分（0~100）',
  MODIFY COLUMN major               VARCHAR(4)    NOT NULL COMMENT '主替料标识：MAIN 主料 / ALT 替料',
  MODIFY COLUMN match_status        TINYINT       NOT NULL COMMENT '匹配状态：0 未匹配 / 1 已匹配',
  MODIFY COLUMN risk_level          VARCHAR(8)    NOT NULL COMMENT '风险等级：GREEN 绿 / YELLOW 黄 / ORANGE 橙 / RED 红 / GRAY 灰（未匹配）',
  MODIFY COLUMN reason_codes        JSON          NOT NULL COMMENT '原因代码数组（JSON）',
  MODIFY COLUMN reason_text         TEXT          DEFAULT NULL COMMENT '风险原因文字说明',
  MODIFY COLUMN alt_candidates      JSON          DEFAULT NULL COMMENT '备选候选列表（JSON）',
  MODIFY COLUMN filtered_out        JSON          DEFAULT NULL COMMENT '被过滤掉的候选及原因（JSON）',
  MODIFY COLUMN review_decision     VARCHAR(16)   DEFAULT NULL COMMENT '审核决策：CONFIRM 确认 / PICK_2 改选候选2 / PICK_3 改选候选3 / SPECIFY 人工指定 / REJECT 驳回 / NONE 无结论',
  MODIFY COLUMN final_material_code VARCHAR(32)   DEFAULT NULL COMMENT '审核后最终采用的物料编码',
  MODIFY COLUMN reviewer_comment    TEXT          DEFAULT NULL COMMENT '审核备注',
  MODIFY COLUMN cust_material_no    VARCHAR(128)  DEFAULT NULL COMMENT '客户物料编码（冗余）',
  MODIFY COLUMN mpn_a               VARCHAR(255)  DEFAULT NULL COMMENT '客户MPN（冗余）',
  MODIFY COLUMN description         VARCHAR(512)  DEFAULT NULL COMMENT '描述/规格（冗余）',
  MODIFY COLUMN wrapper             VARCHAR(128)  DEFAULT NULL COMMENT '封装（冗余）',
  MODIFY COLUMN mpn_norm            VARCHAR(255)  DEFAULT NULL COMMENT 'MPN归一化结果',
  MODIFY COLUMN cross_check_status  VARCHAR(12)   DEFAULT NULL COMMENT '交叉校验状态：PASS 通过 / WARN 软属性偏差 / FAIL 硬属性冲突 / SKIPPED 跳过',
  MODIFY COLUMN cross_check_detail  JSON          DEFAULT NULL COMMENT '交叉校验详情（JSON）';


-- ------------------------------------------------------------
-- 7. bom_review 审核提交
-- ------------------------------------------------------------
ALTER TABLE bom_review
  MODIFY COLUMN id             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id      VARCHAR(64) NOT NULL COMMENT '租户标识',
  MODIFY COLUMN job_id         BIGINT      NOT NULL COMMENT '所属转换任务ID（关联 bom_job.id）',
  MODIFY COLUMN upload_file_id BIGINT      NOT NULL COMMENT '回传的审核工作簿文件ID（关联 bom_file.id）',
  MODIFY COLUMN reviewer_id    VARCHAR(64) NOT NULL COMMENT '审核人工号',
  MODIFY COLUMN status         VARCHAR(12) NOT NULL COMMENT '审核状态：PROCESSING 处理中 / ACCEPTED 全部通过 / PARTIAL 部分通过 / REJECTED 被拒绝',
  MODIFY COLUMN summary        JSON        DEFAULT NULL COMMENT '审核汇总信息（JSON）',
  MODIFY COLUMN created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间';


-- ------------------------------------------------------------
-- 8. bom_review_line 审核逐行结论
-- ------------------------------------------------------------
ALTER TABLE bom_review_line
  MODIFY COLUMN id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id      VARCHAR(64)  NOT NULL COMMENT '租户标识',
  MODIFY COLUMN review_id      BIGINT       NOT NULL COMMENT '所属审核提交ID（关联 bom_review.id）',
  MODIFY COLUMN result_id      BIGINT       NOT NULL COMMENT '对应的匹配结果行ID（关联 bom_match_result.id）',
  MODIFY COLUMN decision       VARCHAR(16)  NOT NULL COMMENT '审核决策：CONFIRM 确认 / PICK_2 改选候选2 / PICK_3 改选候选3 / SPECIFY 人工指定 / REJECT 驳回 / NONE 无结论',
  MODIFY COLUMN specified_code VARCHAR(32)  DEFAULT NULL COMMENT '指定（或改选）的物料编码',
  MODIFY COLUMN `comment`      TEXT         DEFAULT NULL COMMENT '审核备注',
  MODIFY COLUMN `valid`        TINYINT(1)   NOT NULL COMMENT '该行结论是否有效：0 无效 / 1 有效',
  MODIFY COLUMN invalid_reason VARCHAR(128) DEFAULT NULL COMMENT '结论无效的原因';


-- ------------------------------------------------------------
-- 9. bom_match_history 审核确认沉淀（第0级使用）
-- ------------------------------------------------------------
ALTER TABLE bom_match_history
  MODIFY COLUMN id                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id          VARCHAR(64)  NOT NULL COMMENT '租户标识',
  MODIFY COLUMN customer_code      VARCHAR(64)  NOT NULL COMMENT '客户编码',
  MODIFY COLUMN rule_type          VARCHAR(16)  NOT NULL COMMENT '规则类型：default 默认规则 / special 特殊规则',
  MODIFY COLUMN group_abbreviation VARCHAR(64)  DEFAULT NULL COMMENT '集团简称',
  MODIFY COLUMN cust_material_no   VARCHAR(128) DEFAULT NULL COMMENT '客户物料编码（匹配键1）',
  MODIFY COLUMN mpn_norm           VARCHAR(255) DEFAULT NULL COMMENT '归一化后的MPN（匹配键2）',
  MODIFY COLUMN desc_hash          CHAR(40)     DEFAULT NULL COMMENT '描述+封装的哈希值（匹配键3，SHA-1）',
  MODIFY COLUMN level4_code        VARCHAR(16)  DEFAULT NULL COMMENT 'L4分类编码',
  MODIFY COLUMN material_code      VARCHAR(32)  NOT NULL COMMENT '审核确认的物料编码',
  MODIFY COLUMN decision           VARCHAR(16)  NOT NULL COMMENT '审核决策：CONFIRM 确认 / PICK 改选 / SPECIFY 人工指定',
  MODIFY COLUMN original_code      VARCHAR(32)  DEFAULT NULL COMMENT '系统原推荐的物料编码',
  MODIFY COLUMN original_source    VARCHAR(16)  DEFAULT NULL COMMENT '系统原推荐的匹配来源',
  MODIFY COLUMN job_id             BIGINT       NOT NULL COMMENT '沉淀来源的转换任务ID（关联 bom_job.id）',
  MODIFY COLUMN reviewer_id        VARCHAR(64)  NOT NULL COMMENT '审核人工号',
  MODIFY COLUMN confirmed_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '审核确认时间',
  MODIFY COLUMN is_valid           TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否有效：0 已失效（不再被第0级复用） / 1 有效',
  MODIFY COLUMN invalid_reason     VARCHAR(64)  DEFAULT NULL COMMENT '失效原因';


-- ------------------------------------------------------------
-- 10. bom_column_profile 客户列映射模板
-- ------------------------------------------------------------
ALTER TABLE bom_column_profile
  MODIFY COLUMN id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id         VARCHAR(64)  NOT NULL COMMENT '租户标识',
  MODIFY COLUMN customer_code     VARCHAR(64)  NOT NULL COMMENT '客户编码',
  MODIFY COLUMN profile_name      VARCHAR(128) NOT NULL COMMENT '模板名称',
  MODIFY COLUMN header_signature  CHAR(40)     NOT NULL COMMENT '表头签名（列头内容的SHA-1，用于模板去重与命中）',
  MODIFY COLUMN header_row_offset INT          DEFAULT NULL COMMENT '表头行偏移（表头所在行号）',
  MODIFY COLUMN `mapping`         JSON         NOT NULL COMMENT '列映射关系（JSON：标准模板字段 → 客户列名）',
  MODIFY COLUMN auto_confirm      TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否自动确认：0 需用户确认 / 1 命中后自动确认',
  MODIFY COLUMN `source`          VARCHAR(16)  NOT NULL COMMENT '模板来源：AGENT 由Agent沉淀 / IMPORTED_FROM_BM 从现有匹配服务导入',
  MODIFY COLUMN created_by        VARCHAR(64)  NOT NULL COMMENT '创建人工号',
  MODIFY COLUMN created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  MODIFY COLUMN updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间';


-- ------------------------------------------------------------
-- 11. bom_llm_call LLM调用记录与计量
-- ------------------------------------------------------------
ALTER TABLE bom_llm_call
  MODIFY COLUMN id             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN tenant_id      VARCHAR(64) NOT NULL COMMENT '租户标识',
  MODIFY COLUMN job_id         BIGINT      DEFAULT NULL COMMENT '所属转换任务ID（关联 bom_job.id，离线调用为空）',
  MODIFY COLUMN owner_id       VARCHAR(64) DEFAULT NULL COMMENT '调用发起人工号',
  MODIFY COLUMN node           VARCHAR(24) NOT NULL COMMENT 'LLM调用节点：COLUMN_MAPPING 列映射 / L4_PARAM L4判定与参数抽取 / ADJUDICATE 候选裁决 / EXPLAIN 风险说明 / OFFLINE_BACKFILL 离线回填 / JEV_L1_CLASSIFY JEV一级分类 / JEV_L4_CLASSIFY JEV四级分类',
  MODIFY COLUMN model          VARCHAR(64) NOT NULL COMMENT '使用的模型名称',
  MODIFY COLUMN prompt_version VARCHAR(16) NOT NULL COMMENT '提示词版本',
  MODIFY COLUMN batch_size     INT         DEFAULT NULL COMMENT '本次调用的批大小（行数）',
  MODIFY COLUMN input_tokens   INT         DEFAULT NULL COMMENT '输入Token数',
  MODIFY COLUMN output_tokens  INT         DEFAULT NULL COMMENT '输出Token数',
  MODIFY COLUMN latency_ms     INT         DEFAULT NULL COMMENT '调用耗时（毫秒）',
  MODIFY COLUMN attempt        TINYINT     NOT NULL COMMENT '第几次尝试（重试计数）',
  MODIFY COLUMN status         VARCHAR(12) NOT NULL COMMENT '调用结果：OK 成功 / SCHEMA_ERROR 输出格式不符 / TIMEOUT 超时 / API_ERROR 接口错误',
  MODIFY COLUMN request_digest JSON        DEFAULT NULL COMMENT '请求摘要（JSON）',
  MODIFY COLUMN response_text  TEXT        DEFAULT NULL COMMENT '模型响应原文',
  MODIFY COLUMN created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间';


-- ------------------------------------------------------------
-- 12. bom_l4_match_profile L4参数匹配策略
-- ------------------------------------------------------------
ALTER TABLE bom_l4_match_profile
  MODIFY COLUMN level4_code  VARCHAR(16) NOT NULL COMMENT 'L4分类编码（主键）',
  MODIFY COLUMN enabled      TINYINT(1)  NOT NULL COMMENT '是否启用该策略：0 停用 / 1 启用',
  MODIFY COLUMN hard_attrs   JSON        NOT NULL COMMENT '硬约束属性代码数组（JSON），如 ["capacity","voltage","encapsulation"]',
  MODIFY COLUMN soft_attrs   JSON        NOT NULL COMMENT '软约束属性代码数组（JSON）',
  MODIFY COLUMN soft_weights JSON        NOT NULL COMMENT '软约束权重映射（JSON对象），如 {"tolerance":0.3}',
  MODIFY COLUMN `source`     VARCHAR(8)  NOT NULL COMMENT '策略来源：AUTO 自动生成 / MANUAL 人工维护',
  MODIFY COLUMN note         TEXT        DEFAULT NULL COMMENT '备注',
  MODIFY COLUMN updated_by   VARCHAR(64) DEFAULT NULL COMMENT '最后更新人',
  MODIFY COLUMN updated_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后更新时间';


-- ------------------------------------------------------------
-- 13. bom_attr_unit_pair 数值属性与单位属性配对
-- ------------------------------------------------------------
ALTER TABLE bom_attr_unit_pair
  MODIFY COLUMN value_attr    VARCHAR(64) NOT NULL COMMENT '值属性代码，如 capacity / voltage / resistance',
  MODIFY COLUMN unit_attr     VARCHAR(64) DEFAULT NULL COMMENT '对应的单位属性代码，如 unitOfCapacity；值内嵌单位时为空',
  MODIFY COLUMN quantity_kind VARCHAR(16) NOT NULL COMMENT '量纲类型：CAPACITANCE 电容 / RESISTANCE 电阻 / VOLTAGE 电压 / CURRENT 电流 / POWER 功率 / INDUCTANCE 电感 / FREQUENCY 频率 / LENGTH 长度 / TEMPERATURE 温度 / NONE 无量纲',
  MODIFY COLUMN base_unit     VARCHAR(8)  NOT NULL COMMENT '基准单位：F / Ω / V / A / W / H / Hz / mm / ℃';


-- ------------------------------------------------------------
-- 14. bom_value_alias 属性取值别名
-- ------------------------------------------------------------
ALTER TABLE bom_value_alias
  MODIFY COLUMN id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN attribute_code VARCHAR(64)  NOT NULL COMMENT '属性代码，"*"表示通用',
  MODIFY COLUMN level4_code    VARCHAR(16)  DEFAULT NULL COMMENT 'L4编码，为空表示所有L4通用',
  MODIFY COLUMN alias          VARCHAR(128) NOT NULL COMMENT '别名值，如 "±10%"、"805"',
  MODIFY COLUMN canonical      VARCHAR(128) NOT NULL COMMENT '规范值，如 "K"、"0805"';


-- ------------------------------------------------------------
-- 15. bom_mpn_suffix_rule MPN包装/后缀规则
-- ------------------------------------------------------------
ALTER TABLE bom_mpn_suffix_rule
  MODIFY COLUMN id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN manufacturer_code VARCHAR(64)  DEFAULT NULL COMMENT '制造商代码，为空表示通用规则',
  MODIFY COLUMN suffix_regex      VARCHAR(128) NOT NULL COMMENT '匹配后缀的正则表达式',
  MODIFY COLUMN note              VARCHAR(255) DEFAULT NULL COMMENT '备注';


-- ------------------------------------------------------------
-- 16. bom_mfr_alias 制造商名称别名映射
-- ------------------------------------------------------------
ALTER TABLE bom_mfr_alias
  MODIFY COLUMN id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID（自增）',
  MODIFY COLUMN alias_name     VARCHAR(255) NOT NULL COMMENT '别名（大写存储）',
  MODIFY COLUMN canonical_name VARCHAR(255) NOT NULL COMMENT '标准名称';


-- ------------------------------------------------------------
-- 17. bom_material_category 物料四级分类树
-- ------------------------------------------------------------
ALTER TABLE bom_material_category
  MODIFY COLUMN level4_code          VARCHAR(16)  NOT NULL COMMENT 'L4编码（主键，唯一键）',
  MODIFY COLUMN level1_code          VARCHAR(4)   NOT NULL COMMENT 'L1大类编码',
  MODIFY COLUMN level1_name          VARCHAR(64)  NOT NULL COMMENT 'L1大类名称',
  MODIFY COLUMN level2_code          VARCHAR(8)   NOT NULL COMMENT 'L2编码',
  MODIFY COLUMN level2_name          VARCHAR(64)  NOT NULL COMMENT 'L2名称',
  MODIFY COLUMN level3_code          VARCHAR(12)  NOT NULL COMMENT 'L3编码',
  MODIFY COLUMN level3_name          VARCHAR(64)  NOT NULL COMMENT 'L3名称',
  MODIFY COLUMN level4_name          VARCHAR(128) NOT NULL COMMENT 'L4名称',
  MODIFY COLUMN level4_name_en       VARCHAR(128) DEFAULT NULL COMMENT 'L4英文名',
  MODIFY COLUMN component_short_name VARCHAR(32)  DEFAULT NULL COMMENT '简称（如 RES, CAP）',
  MODIFY COLUMN functionality        TEXT         DEFAULT NULL COMMENT '功能描述',
  MODIFY COLUMN purpose              TEXT         DEFAULT NULL COMMENT '用途',
  MODIFY COLUMN working_principle    TEXT         DEFAULT NULL COMMENT '工作原理',
  MODIFY COLUMN standard_type        VARCHAR(16)  DEFAULT NULL COMMENT '标准件/非标准件',
  MODIFY COLUMN preferred            VARCHAR(4)   DEFAULT NULL COMMENT '是否涉及优选',
  MODIFY COLUMN synced_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '同步时间';


-- ------------------------------------------------------------
-- 18. material_master_mirror 物料主数据镜像
-- ------------------------------------------------------------
ALTER TABLE material_master_mirror
  MODIFY COLUMN material_code     VARCHAR(32)  NOT NULL COMMENT '物料编码（主键）',
  MODIFY COLUMN material_name     VARCHAR(255) DEFAULT NULL COMMENT '物料名称',
  MODIFY COLUMN status            VARCHAR(8)   NOT NULL COMMENT '物料状态：AP / CA / NA / YF / ...',
  MODIFY COLUMN level4_code       VARCHAR(16)  DEFAULT NULL COMMENT 'L4分类编码',
  MODIFY COLUMN manufacturer_code VARCHAR(64)  DEFAULT NULL COMMENT '制造商代码',
  MODIFY COLUMN manufacturer_name VARCHAR(255) DEFAULT NULL COMMENT '制造商名称',
  MODIFY COLUMN refreshed_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '镜像刷新时间';


-- ------------------------------------------------------------
-- 19. material_param_norm 物料归一化参数
-- ------------------------------------------------------------
ALTER TABLE material_param_norm
  MODIFY COLUMN material_code  VARCHAR(32)    NOT NULL COMMENT '物料编码（联合主键之一）',
  MODIFY COLUMN level4_code    VARCHAR(16)    NOT NULL COMMENT 'L4分类编码',
  MODIFY COLUMN attribute_code VARCHAR(64)    NOT NULL COMMENT '逻辑属性代码（联合主键之一，单位已并入数值属性）',
  MODIFY COLUMN norm_text      VARCHAR(255)   DEFAULT NULL COMMENT '文本归一化值（文本型属性、公差等）',
  MODIFY COLUMN norm_number    DECIMAL(30,12) DEFAULT NULL COMMENT '数值归一化值（换算到基准单位后）',
  MODIFY COLUMN `source`       VARCHAR(12)    NOT NULL COMMENT '参数来源：ATTR 物料属性 / DESC_PARSE 描述解析 / LLM_BACKFILL LLM回填';
