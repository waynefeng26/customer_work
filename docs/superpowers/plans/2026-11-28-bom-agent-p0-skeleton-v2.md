# BOM 转换 Agent P0 骨架 实施计划（V2——架构修正）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

> **V2 核心修正**：BOM Agent 是**编排器**（Orchestrator），通过 REST API 调用现有 SpringBoot BOM 匹配服务完成确定性处理（文件解析、Level 1~3 匹配、筛选、主替料），自己只负责 AI 增强层（Level 0 历史、Level 4 参数、AI 列映射、MPN 增强、审核工作簿）和任务编排。**不再自建匹配引擎、不再需要物料镜像表。**
>
> 相对 V1 的主要变化：
> - ❌ 移除 `bom_job_source_row`、`bom_job_line`、`bom_match_key` 表（文件解析/行整理/匹配键由现有服务管理）
> - ❌ 移除全部物料镜像表（`bom_material_*`、`material_*`，共 6 张）
> - ❌ 移除 `MatchingMapper.xml`、`FilterMapper.xml`（匹配/筛选 SQL 在现有服务侧）
> - ❌ 移除 `parsing/`、`normalize/`、`matching/`、`rules/`、`etl/` 包
> - ✅ 新增 `BomServiceClientConfig`（现有服务 HTTP Client 配置）
> - ✅ 新增 `client/` 包（现有 BOM 匹配服务 API Client 骨架）
> - ✅ 新增 `enhance/` 包（AI 增强层）
> - ✅ Flyway 从 2 个迁移脚本（26 张表）简化为 2 个迁移脚本（约 16 张表）
> - ✅ Docker Compose 不再需要 PostgreSQL 容器

**Goal:** 创建 `customer-bom-server` Maven 模块骨架，包含数据库迁移脚本（Agent 自有表）、配置、Entity、Mapper、现有服务 API Client 骨架和空包结构，使模块能独立启动并通过基础测试。

**Architecture:** 新建 `customer-bom-server` 作为独立 Spring Boot 3.x MVC 服务（端口 8083），依赖 `customer-work-starter` 获得 Sa-Token / 多租户 / MinIO / 模型管理等基础设施。**通过 REST API 调用现有 SpringBoot BOM 匹配服务**完成确定性匹配，自建 AI 增强层。Agent 自有数据存储在独立的 MySQL `customer_bom` 库中，Flyway 管理迁移。

**Tech Stack:** Java 17, Spring Boot 3.2.5, Spring MVC, MyBatis-Plus 3.5.7, MySQL 8.0, Sa-Token, Flyway, Apache POI, Lombok

## Global Constraints

- Java 17，Spring Boot 3.2.5（与父 POM 一致）
- 包名 `com.richard.fyoung.bom`
- 所有建表语句必须显式 `COLLATE utf8mb4_unicode_ci`（项目编码规范）
- 新增业务表一律带 `tenant_id` 列（除 L4 配置表外）
- BOM 服务使用 Spring MVC（非 WebFlux）
- 迁移脚本里不要写库名前缀（项目编码规范）
- L4 配置表加入 `TENANT_IGNORED_TABLES`
- **不建物料镜像表**——确定性匹配委托现有服务，物料数据在现有服务侧管理

---

### Task 1: Maven 模块与 Application 启动类

**Files:**
- Create: `customer-bom-server/pom.xml`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/BomAgentApplication.java`
- Create: `customer-bom-server/src/main/resources/application.yml`
- Create: `customer-bom-server/src/main/resources/application-dev.yml`
- Create: `customer-bom-server/src/main/resources/application-prod.yml`
- Modify: `pom.xml` (根 POM 添加 module)
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/BomAgentApplicationTest.java`

**Interfaces:**
- Consumes: 根 POM `customer-work-parent` 2.4.0, `customer-work-starter` Maven 依赖
- Produces: 可启动的 Spring Boot 应用 `BomAgentApplication`，端口 8083

> **与 V1 差异**：pom.xml 的 description 和注释更新为"编排器"角色；application.yml 新增 `bom.service-url` 配置项（现有服务地址）。其余基本相同。

- [ ] **Step 1: 在根 POM 添加模块声明**

在 `pom.xml` 的 `<modules>` 中添加：

```xml
<module>customer-bom-server</module>
```

添加位置在 `<module>customer-work-gateway</module>` 之后。

- [ ] **Step 2: 创建 customer-bom-server/pom.xml**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>

    <parent>
        <groupId>io.github.richardfyoung</groupId>
        <artifactId>customer-work-parent</artifactId>
        <version>2.4.0</version>
        <relativePath>../pom.xml</relativePath>
    </parent>

    <artifactId>customer-bom-server</artifactId>
    <packaging>jar</packaging>
    <name>customer-bom-server</name>
    <description>BOM 转换 Agent 编排器：调用现有 BOM 匹配服务 + AI 增强层（Spring MVC）</description>

    <dependencies>
        <!-- 平台基础设施：Sa-Token/多租户/模型/中间件/Store SPI/MinIO/MaterialClassifier -->
        <dependency>
            <groupId>io.github.richardfyoung</groupId>
            <artifactId>customer-work-starter</artifactId>
            <version>${project.version}</version>
        </dependency>
        <!-- Spring MVC -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-web</artifactId>
        </dependency>
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-validation</artifactId>
        </dependency>
        <!-- Sa-Token：与 admin 共享登录态 -->
        <dependency>
            <groupId>cn.dev33</groupId>
            <artifactId>sa-token-spring-boot3-starter</artifactId>
            <version>${sa-token.version}</version>
        </dependency>
        <dependency>
            <groupId>cn.dev33</groupId>
            <artifactId>sa-token-redis-jackson</artifactId>
            <version>${sa-token.version}</version>
        </dependency>
        <!-- 数据库：MyBatis-Plus + MySQL + Flyway -->
        <dependency>
            <groupId>com.baomidou</groupId>
            <artifactId>mybatis-plus-spring-boot3-starter</artifactId>
            <version>${mybatis-plus.version}</version>
        </dependency>
        <dependency>
            <groupId>com.mysql</groupId>
            <artifactId>mysql-connector-j</artifactId>
        </dependency>
        <dependency>
            <groupId>org.flywaydb</groupId>
            <artifactId>flyway-mysql</artifactId>
        </dependency>
        <!-- Excel（审核工作簿生成/回收） -->
        <dependency>
            <groupId>org.apache.poi</groupId>
            <artifactId>poi-ooxml</artifactId>
            <version>5.5.1</version>
        </dependency>
        <dependency>
            <groupId>org.apache.poi</groupId>
            <artifactId>poi</artifactId>
            <version>5.5.1</version>
        </dependency>
        <!-- Redis：Sa-Token 会话 + 分布式锁 + 限流 -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-data-redis</artifactId>
        </dependency>
        <!-- Actuator + Prometheus -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-actuator</artifactId>
        </dependency>
        <dependency>
            <groupId>io.micrometer</groupId>
            <artifactId>micrometer-registry-prometheus</artifactId>
        </dependency>
        <!-- Lombok -->
        <dependency>
            <groupId>org.projectlombok</groupId>
            <artifactId>lombok</artifactId>
            <optional>true</optional>
        </dependency>
        <!-- 测试 -->
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-test</artifactId>
            <scope>test</scope>
        </dependency>
        <dependency>
            <groupId>com.h2database</groupId>
            <artifactId>h2</artifactId>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <plugin>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId>
                <configuration>
                    <excludes>
                        <exclude>
                            <groupId>org.projectlombok</groupId>
                            <artifactId>lombok</artifactId>
                        </exclude>
                    </excludes>
                </configuration>
            </plugin>
        </plugins>
    </build>
</project>
```

- [ ] **Step 3: 创建 Application 启动类**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/BomAgentApplication.java`:

```java
package com.richard.fyoung.bom;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * BOM 转换 Agent 服务入口（编排器角色）。
 * <p>独立 Spring Boot 进程（端口 8083），通过 REST API 调用现有 SpringBoot BOM 匹配服务
 * 完成确定性处理（文件解析、Level 1~3 匹配），自建 AI 增强层（Level 0/4、AI 列映射、审核工作簿）。</p>
 */
@SpringBootApplication
@EnableScheduling
public class BomAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(BomAgentApplication.class, args);
    }
}
```

- [ ] **Step 4: 创建 application.yml**

创建 `customer-bom-server/src/main/resources/application.yml`:

```yaml
server:
  port: 8083

spring:
  application:
    name: customer-bom-server
  datasource:
    url: jdbc:mysql://${BOM_MYSQL_HOST:127.0.0.1}:${BOM_MYSQL_PORT:3306}/${BOM_MYSQL_DB:customer_bom}?useUnicode=true&characterEncoding=utf-8&useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true
    username: ${BOM_MYSQL_USER:root}
    password: ${BOM_MYSQL_PASSWORD:root}
    driver-class-name: com.mysql.cj.jdbc.Driver
  flyway:
    enabled: true
    locations: classpath:db/migration
    baseline-on-migrate: true
  data:
    redis:
      host: ${REDIS_HOST:127.0.0.1}
      port: ${REDIS_PORT:6379}
      password: ${REDIS_PASSWORD:}

# Sa-Token 配置：与 admin 共享同一 Redis 实例
sa-token:
  token-name: satoken
  token-style: uuid
  is-share: true
  is-read-cookie: false
  is-read-header: true
  token-prefix: Bearer

# MyBatis-Plus
mybatis-plus:
  mapper-locations: classpath*:mapper/**/*.xml
  configuration:
    map-underscore-to-camel-case: true
    log-impl: org.apache.ibatis.logging.slf4j.Slf4jImpl
  global-config:
    db-config:
      id-type: auto
      logic-delete-field: deleted
      logic-delete-value: 1
      logic-not-delete-value: 0

# BOM Agent 自定义配置
bom:
  # ★ 现有 SpringBoot BOM 匹配服务地址（V3.2 新增）
  service-url: ${BOM_SERVICE_URL:http://127.0.0.1:8080}
  service-timeout-seconds: 60
  # 业务参数
  dept-prefixes:
    "1": "10"
    "2": "20"
  customer-supply-prefixes:
    - "1030"
    - "2030"
  key-material-ranks:
    - "A"
    - "B"
    - "CCRTL"
  per-job-llm-limit: 3
  worker-poll-interval-ms: 5000
  step-timeout-minutes: 10
  llm-batch-timeout-minutes: 3

# Actuator
management:
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
  metrics:
    tags:
      application: customer-bom-server
```

- [ ] **Step 5: 创建 application-dev.yml 和 application-prod.yml**

与 V1 相同（dev 开启 DEBUG 日志，prod 关闭 Flyway + INFO 日志）。

- [ ] **Step 6: 创建基础启动测试**

与 V1 相同。

- [ ] **Step 7: 验证编译**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

- [ ] **Step 8: 提交**

```bash
git add customer-bom-server/ pom.xml
git commit -m "feat(bom): P0-T1 创建 customer-bom-server Maven 模块与启动类"
```

---

### Task 2: 配置类（Properties / 多租户 / MyBatis / Sa-Token / 现有服务 Client）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomProperties.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomTenantProperties.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomMybatisPlusConfig.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomSecurityConfig.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomServiceClientConfig.java`

**Interfaces:**
- Consumes: `TenantInterceptors.build()` from starter, Sa-Token `SaInterceptor`
- Produces: `BomProperties`, MyBatis 插件链, Sa-Token 路由规则, **RestTemplate for 现有服务**

> **与 V1 差异**：BomTenantProperties 的 ignoredTables 列表**移除全部物料镜像表名**，只保留 L4 配置表；新增 `BomServiceClientConfig`。

- [ ] **Step 1: 创建 BomProperties**

```java
package com.richard.fyoung.bom.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Data
@Component
@ConfigurationProperties(prefix = "bom")
public class BomProperties {

    /** ★ 现有 SpringBoot BOM 匹配服务 URL */
    private String serviceUrl = "http://127.0.0.1:8080";

    /** 现有服务调用超时（秒） */
    private int serviceTimeoutSeconds = 60;

    /** 部门料号前缀映射 */
    private Map<String, String> deptPrefixes = Map.of("1", "10", "2", "20");

    /** 客供料前缀列表 */
    private List<String> customerSupplyPrefixes = List.of("1030", "2030");

    /** 关键料等级列表 */
    private List<String> keyMaterialRanks = List.of("A", "B", "CCRTL");

    /** 单任务 LLM 批次并发上限 */
    private int perJobLlmLimit = 3;

    /** Worker 轮询间隔（毫秒） */
    private long workerPollIntervalMs = 5000;

    /** 确定性步骤超时（分钟） */
    private int stepTimeoutMinutes = 10;

    /** LLM 批次超时（分钟） */
    private int llmBatchTimeoutMinutes = 3;

    /** 步骤级最大重试次数 */
    private int maxStepRetries = 3;

    /** 文件大小上限（字节），默认 20MB */
    private long maxFileSizeBytes = 20 * 1024 * 1024;

    /** 是否启用参数匹配（第 4 级） */
    private boolean enableParamMatch = true;

    /** 是否启用交叉校验 */
    private boolean enableCrossCheck = true;
}
```

- [ ] **Step 2: 创建 BomTenantProperties**

```java
package com.richard.fyoung.bom.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

@Data
@Component
@ConfigurationProperties(prefix = "bom.tenant")
public class BomTenantProperties {

    private boolean enabled = true;
    private String columnName = "tenant_id";

    /**
     * BOM 服务特有的租户忽略表。
     * <p>V3.2: 只有 L4 配置表（全平台共享物料域知识）。
     * 不再包含物料镜像表（已移除，确定性匹配委托现有服务）。</p>
     */
    private List<String> ignoredTables = List.of(
        "bom_l4_match_profile",
        "bom_l4_hint",
        "bom_attr_unit_pair",
        "bom_value_alias",
        "bom_mpn_suffix_rule",
        "bom_mfr_alias"
    );
}
```

- [ ] **Step 3: 创建 BomMybatisPlusConfig**

与 V1 相同（使用 `TenantInterceptors.build()` + `PaginationInnerInterceptor`）。

- [ ] **Step 4: 创建 BomSecurityConfig**

与 V1 相同。

- [ ] **Step 5: 创建 BomServiceClientConfig** ★ V2 新增

```java
package com.richard.fyoung.bom.config;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/**
 * 现有 SpringBoot BOM 匹配服务的 HTTP Client 配置。
 * <p>Agent 通过此 RestTemplate 调用现有服务的 REST API（见设计文档 §2.9）。</p>
 */
@Configuration
public class BomServiceClientConfig {

    @Bean("bomServiceRestTemplate")
    public RestTemplate bomServiceRestTemplate(RestTemplateBuilder builder, BomProperties properties) {
        return builder
            .rootUri(properties.getServiceUrl())
            .connectTimeout(Duration.ofSeconds(10))
            .readTimeout(Duration.ofSeconds(properties.getServiceTimeoutSeconds()))
            .build();
    }
}
```

- [ ] **Step 6: 编译验证 & 提交**

---

### Task 3: Flyway V1 — Agent 核心业务表（MySQL 语法）

**Files:**
- Create: `customer-bom-server/src/main/resources/db/migration/V1__init_agent_core_tables.sql`

**Interfaces:**
- Produces: MySQL 表 `bom_file`, `bom_job`, `bom_task`, `bom_param_extraction`, `bom_match_candidate`, `bom_match_result`, `bom_review`, `bom_review_line`, `bom_match_history`, `bom_column_profile`, `bom_llm_call`

> **与 V1 差异**：移除 `bom_job_source_row`、`bom_job_line`、`bom_match_key`（文件解析/行整理/匹配键由现有服务管理）。保留 `bom_param_extraction`、`bom_match_candidate`、`bom_match_result`（Agent 的 Level 0/4 增强结果）。

- [ ] **Step 1: 创建 V1 迁移脚本**

创建 `customer-bom-server/src/main/resources/db/migration/V1__init_agent_core_tables.sql`:

```sql
-- ============================================================
-- BOM Agent 核心业务表（MySQL 8.0）V2
-- 编排器架构：只包含 Agent 自有表，不含文件解析/行整理/匹配键/物料镜像
-- ============================================================

-- 上传文件元数据
CREATE TABLE bom_file (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  file_uuid     VARCHAR(36) NOT NULL,
  purpose       VARCHAR(20) NOT NULL COMMENT 'SOURCE / REVIEW_EXPORT / REVIEW_UPLOAD / FINAL_EXPORT',
  original_name VARCHAR(255) NOT NULL,
  storage_path  VARCHAR(500) NOT NULL,
  size_bytes    BIGINT NOT NULL,
  sha256        CHAR(64) NOT NULL,
  uploaded_by   VARCHAR(64) NOT NULL,
  created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_file_uuid (file_uuid)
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
  -- ★ V2 新增：现有服务的任务追踪
  ext_job_id       VARCHAR(64) DEFAULT NULL COMMENT '现有 BOM 匹配服务的 jobId',
  ext_status       VARCHAR(24) DEFAULT NULL COMMENT '现有服务的任务状态',
  ext_result_synced TINYINT(1) NOT NULL DEFAULT 0 COMMENT '现有服务结果是否已同步',
  --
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
```

- [ ] **Step 2: 验证 & 提交**

---

### Task 4: Flyway V2 — L4 配置表

**Files:**
- Create: `customer-bom-server/src/main/resources/db/migration/V2__l4_config_tables.sql`

**Interfaces:**
- Produces: MySQL 表 `bom_l4_match_profile`, `bom_l4_hint`, `bom_attr_unit_pair`, `bom_value_alias`, `bom_mpn_suffix_rule`, `bom_mfr_alias`

> **与 V1 差异**：只保留 L4 配置表。**全部物料镜像表已移除**（`bom_material_master`、`bom_material_avl`、`bom_customer_info`、`bom_mpn_index`、`material_mpn_norm`、`material_param_norm`，共 6 张）。

- [ ] **Step 1: 创建 V2 迁移脚本**

```sql
-- ============================================================
-- BOM Agent L4 配置表（MySQL 8.0）V2
-- 不参与租户过滤（已加入 BomTenantProperties.ignoredTables）
-- V3.2: 移除全部物料镜像表（确定性匹配委托现有服务）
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
```

- [ ] **Step 2: 提交**

---

### Task 5: 枚举与 Entity 类

**Files:** 枚举类 + Agent 自有表的 Entity DO

> **与 V1 差异**：移除 `BomJobSourceRowDO`、`BomJobLineDO`、`BomMatchKeyDO`（不再有对应的表）。`BomJobDO` 新增 `extJobId`、`extStatus`、`extResultSynced` 字段（追踪现有服务的任务状态）。`BomMatchCandidateDO` 和 `BomParamExtractionDO` 使用 `extRowId`（现有服务的行标识）替代 `keyId`。枚举类基本不变。

- [ ] **Step 1: 创建枚举类**

与 V1 基本相同。唯一变化：`TaskType` 增加 `EXT_POLL`（轮询现有服务状态的任务类型）。

```java
package com.richard.fyoung.bom.domain.enums;

public enum TaskType {
    STEP, LLM_BATCH, EXT_POLL
}
```

- [ ] **Step 2: 创建 Entity 类**

**Entity 清单**（11 个 DO，V1 是 14 个）：

| Entity | 对应表 | V1→V2 变化 |
|--------|--------|-----------|
| `BomFileDO` | `bom_file` | 不变 |
| `BomJobDO` | `bom_job` | 新增 `extJobId`/`extStatus`/`extResultSynced` |
| `BomTaskDO` | `bom_task` | `taskType` 增加 `EXT_POLL` |
| `BomParamExtractionDO` | `bom_param_extraction` | `keyId` → `extRowId` |
| `BomMatchCandidateDO` | `bom_match_candidate` | `keyId` → `extRowId`，`source` 限定 HISTORY/PARAM/KEYWORD |
| `BomMatchResultDO` | `bom_match_result` | `lineId` → `extRowId` |
| `BomReviewDO` | `bom_review` | 不变 |
| `BomReviewLineDO` | `bom_review_line` | 不变 |
| `BomMatchHistoryDO` | `bom_match_history` | 不变 |
| `BomColumnProfileDO` | `bom_column_profile` | 不变 |
| `BomLlmCallDO` | `bom_llm_call` | 不变 |
| ~~`BomJobSourceRowDO`~~ | — | ❌ 移除 |
| ~~`BomJobLineDO`~~ | — | ❌ 移除 |
| ~~`BomMatchKeyDO`~~ | — | ❌ 移除 |

每个 Entity 的结构与对应的 DDL 一致，使用 `@TableName` + `@TableId(type = IdType.AUTO)` + `@Data`。

- [ ] **Step 3: 枚举测试 & 提交**

---

### Task 6: Mapper 接口与 XML

**Files:** 11 个 Mapper 接口 + 2 个 XML 骨架

> **与 V1 差异**：移除 `BomJobSourceRowMapper`、`BomJobLineMapper`、`BomMatchKeyMapper`（不再有对应的表）。移除 `MatchingMapper.xml` 和 `FilterMapper.xml`（匹配/筛选 SQL 在现有服务侧）。新增 `HistoryMatchMapper.xml` 和 `ReviewMapper.xml`（Agent 自有的复杂查询）。

- [ ] **Step 1: 创建 Mapper 接口**

**Mapper 清单**（11 个）：
`BomFileMapper`, `BomJobMapper`, `BomTaskMapper`, `BomParamExtractionMapper`, `BomMatchCandidateMapper`, `BomMatchResultMapper`, `BomReviewMapper`, `BomReviewLineMapper`, `BomMatchHistoryMapper`, `BomColumnProfileMapper`, `BomLlmCallMapper`

每个接口统一模式：`@Mapper public interface XxxMapper extends BaseMapper<XxxDO> {}`

- [ ] **Step 2: 创建 Mapper XML 骨架**

`HistoryMatchMapper.xml`（Level 0 历史匹配查询，后续阶段填充）
`ReviewMapper.xml`（审核工作簿相关查询，后续阶段填充）

- [ ] **Step 3: 编译验证 & 提交**

---

### Task 7: 现有服务 API Client 骨架 + 格式转换层 ★ V2→V3 重写

> **V3 变更**：经代码审查确认，匹配服务的 3 个假设 API（upload/detect/execute）实际上是**单一接口** `POST /bmcustomerbom/bmCustomerBom/add`。
> 原 6 个 DTO 删除，重建为 4 个对齐真实接口的 DTO。同时新增格式转换层（`convert/` 包），因匹配服务只支持 1 个固定模板。

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/client/BomServiceClient.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/client/dto/CreateBomRequest.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/client/dto/BomStatusResponse.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/client/dto/EarlyBomQuery.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/client/dto/EarlyBomPageResponse.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/client/dto/SupplementRequest.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/convert/ExcelConvertService.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/convert/ExcelParseResult.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/convert/ColumnMappingResult.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/convert/impl/ExcelConvertServiceImpl.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomProperties.java`（加 `transformTemplateId`）
- Modify: `customer-bom-server/src/main/resources/application.yml`（加 `transform-template-id` 配置）

**Interfaces:**
- Consumes: `bomServiceRestTemplate` (Task 2)，现有已有接口（见设计文档 §2.9）
- Produces: `BomServiceClient` 封装 + `ExcelConvertService` 格式转换接口——P0 阶段均为方法骨架 + UnsupportedOperationException

> **设计意图**：
> 1. P0 阶段只创建 Client 骨架（方法签名 + DTO），实际调用在 P1 实现。**无需等 P-API 并行工作项**，现有匹配服务接口已可用。
> 2. 格式转换层（`convert/`）P0 建好接口和空实现，P1/P2 逐步填充逻辑。

- [x] **Step 1: 创建 DTO（对齐真实接口）**

```java
// CreateBomRequest.java — 对齐 BmCustomerBom 实体字段
@Data @Builder
public class CreateBomRequest {
    private String custId;                // 客户编码
    private String projectNo;             // 项目编号
    private String custVersionNo;         // 客户版本号
    private String importFilePath;        // ★ 已转换为标准格式的 Excel URL
    private String transformTemplateId;   // ★ 固定模板 ID（从 BomProperties 获取）
    private String dept;                  // "1"=汽车电子(20前缀)
    private String mergeTags;             // "1"=合并, "2"=合并+等级
    private String materialStatus;        // 逗号分隔, e.g. "AA,AT"
    private String isCustomerSupply;      // "1"=过滤客供料
    private String loaIdentification;     // "1"=过滤 LOA
    private String amlMatchBrand;         // "1"=强制品牌匹配
    private String remarks;
}

// BomStatusResponse.java — 对齐 queryById 返回
@Data
public class BomStatusResponse {
    private String id;
    private String custId;
    private String projectNo;
    private String importNo;             // ★ 查询结果时的必要参数
    private Integer transformHrtBom;     // ★ 0=完成, 1=转换中, 2=失败
    private String transformTemplateId;
    private String importFilePath;
    private String importFileName;
}

// EarlyBomQuery.java — 对齐 /bom/bmHetEarlyBom/list 查询参数
@Data @Builder
public class EarlyBomQuery {
    private String custNo;               // 必填
    private String importNo;             // 必填，从 BomStatusResponse 获取
    private String projectNo;
    private String major;                // MAIN/ALT
    private Integer status;              // 0=未匹配, 1=已匹配, null=全部
    @Builder.Default private int pageNo = 1;
    @Builder.Default private int pageSize = 1000;
}

// EarlyBomPageResponse.java — 对齐 BmHetEarlyBom 分页结果
@Data
public class EarlyBomPageResponse {
    private boolean success;
    private PageData result;

    @Data
    public static class PageData {
        private List<EarlyBomRow> records;
        private long total;
        private long size;
        private long current;
    }

    @Data
    public static class EarlyBomRow {
        private String id;
        private Integer generateNum;
        private String custMaterialNo;
        private String custMaterialType;
        private String description;
        private String wrapper;
        private String tagNum;
        private Double num;
        private String unit;
        private String mpnMaterialNoA;    // 客供制造商名称
        private String mpnA;              // 客供 MPN
        private String hetMaterialNo;     // HET 物料编码（已匹配时有值）
        private String materialName;
        private String hetMpn;
        private String manufacturerName;
        private String major;             // MAIN/ALT
        private Integer status;           // 0=未匹配, 1=已匹配
        private String remarks;
        private String materialRank;
        private String custNo;
        private String projectNo;
        private String importNo;
        private String customerBomId;
    }
}
```

- [x] **Step 2: 创建 BomServiceClient（对齐真实接口）**

```java
@Slf4j
@Component
public class BomServiceClient {

    private final RestTemplate restTemplate;
    private final BomProperties bomProperties;

    public BomServiceClient(@Qualifier("bomServiceRestTemplate") RestTemplate restTemplate,
                            BomProperties bomProperties) {
        this.restTemplate = restTemplate;
        this.bomProperties = bomProperties;
    }

    /**
     * 触发 BOM 转换匹配（单接口完成全流程）。
     * 对应：POST /bmcustomerbom/bmCustomerBom/add
     * @return BOM 记录 ID（用于后续 getConvertStatus 轮询）
     */
    public String createCustomerBom(CreateBomRequest request) {
        throw new UnsupportedOperationException("P1 阶段实现");
    }

    /**
     * 查询转换状态。
     * 对应：GET /bmcustomerbom/bmCustomerBom/queryById?id={bomId}
     * transformHrtBom: 0=完成, 1=转换中, 2=失败
     */
    public BomStatusResponse getConvertStatus(String bomId) {
        throw new UnsupportedOperationException("P1 阶段实现");
    }

    /**
     * 分页查询匹配结果（已匹配+未匹配行）。
     * 对应：GET /bom/bmHetEarlyBom/list?custNo={}&importNo={}&status={}
     */
    public EarlyBomPageResponse getEarlyBomList(EarlyBomQuery query) {
        throw new UnsupportedOperationException("P1 阶段实现");
    }

    /** Agent 补充增强结果 */
    public Map<String, Object> supplementResult(String bomId, SupplementRequest request) {
        throw new UnsupportedOperationException("P1 阶段实现");
    }

    /** 回写最终确认的早期 BOM */
    public Map<String, Object> writeEarlyBom(String bomId, String reviewId) {
        throw new UnsupportedOperationException("P1 阶段实现");
    }

    /** 回写编码映射 */
    public Map<String, Object> writeMapping(Map<String, Object> mappings) {
        throw new UnsupportedOperationException("P1 阶段实现");
    }
}
```

- [x] **Step 3: 创建格式转换层（convert/ 包）**

```java
// ExcelConvertService.java — 接口
public interface ExcelConvertService {
    /** 解析 Excel 文件获取 sheet 和列头信息 */
    ExcelParseResult parseHeaders(InputStream excelStream, String fileName);

    /** 推断列映射（优先历史 profile → AI 推断 → 人工确认） */
    ColumnMappingResult inferColumnMapping(ExcelParseResult parseResult, String customerCode);

    /** 生成标准模板格式的 Excel 文件 */
    InputStream convert(InputStream sourceExcel, ColumnMappingResult mapping, int headerRow);
}

// ExcelConvertServiceImpl.java — P0 空实现
@Slf4j @Service
public class ExcelConvertServiceImpl implements ExcelConvertService {
    @Override
    public ExcelParseResult parseHeaders(...) {
        throw new UnsupportedOperationException("P1 阶段实现");
    }
    @Override
    public ColumnMappingResult inferColumnMapping(...) {
        throw new UnsupportedOperationException("P2 阶段实现 AI 推断");
    }
    @Override
    public InputStream convert(...) {
        throw new UnsupportedOperationException("P1 阶段实现");
    }
}
```

- [x] **Step 4: BomProperties 新增配置**

```java
// BomProperties.java — 新增字段
private String transformTemplateId = "c1e57ffbffb34af99e22b794e92c5182";

// application.yml — 新增配置行
bom:
  service-url: ${BOM_SERVICE_URL:http://localhost:8080}
  service-timeout-seconds: ${BOM_SERVICE_TIMEOUT:30}
  transform-template-id: ${BOM_TRANSFORM_TEMPLATE_ID:c1e57ffbffb34af99e22b794e92c5182}  # ★ 固定模板
```

- [x] **Step 5: 编译验证 & 提交**

```bash
$env:JAVA_HOME = "D:\Program Files\Java\jdk-17"
mvn compile -f customer-bom-server/pom.xml -q  # 68 源文件全部编译通过
```

---

### Task 8: REST Controller 骨架 + DTO + 统一响应

> **与 V1 相同**，只有以下细微差异：
> - `FileController` 不再处理文件解析（由现有服务完成），只管理上传元数据
> - Controller 注释更新为"编排器"角色

与 V1 的 Task 7 完全相同的结构，包括：
- `BomResponse<T>` 统一响应
- `BomErrorCode` 错误码
- `CreateJobRequest` / `JobDetailResponse` / `ConfirmMappingRequest` DTO
- `JobController` / `FileController` / `MappingController` / `ReviewController`
- `GlobalExceptionHandler`

- [ ] **Step 1~6: 与 V1 Task 7 相同**

---

### Task 9: 空包结构 + Docker Compose + 健康检查

**Files:**（包结构与 V1 不同）
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/enhance/package-info.java` ★ 替代 matching/rules
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/review/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/llm/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/platform/package-info.java`
- Create: `customer-bom-server/src/main/resources/prompts/column_mapping/v1.md`
- Create: `customer-bom-server/src/main/resources/prompts/explain/v1.md`
- Create: `customer-bom-server/docker/docker-compose.dev.yml`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/HealthController.java`

> **与 V1 差异**：
> - ❌ 移除 `parsing/`、`normalize/`、`matching/`、`rules/`、`etl/` 包
> - ✅ 新增 `enhance/`（AI 增强层）
> - Docker Compose 不再需要 PostgreSQL 容器（无物料镜像同步）

- [ ] **Step 1: 创建 package-info.java**

```java
/** 任务编排：状态机、任务队列、Worker 调度（P1 编排 MVP 阶段实现）。 */
package com.richard.fyoung.bom.pipeline;
```

```java
/** AI 增强层：Level 0 历史、Level 4 参数、MPN 增强、交叉校验、风险分级（P3~P5 阶段实现）。 */
package com.richard.fyoung.bom.enhance;
```

```java
/** 审核：工作簿导出/回收、审核结果落库、历史沉淀（P6 阶段实现）。 */
package com.richard.fyoung.bom.review;
```

```java
/** LLM 节点：模型网关、列映射推断、风险说明（P2 阶段实现）。 */
package com.richard.fyoung.bom.llm;
```

```java
/** 平台集成：Admin Agent 注册、配置变更监听、成本上报（P6 阶段实现）。 */
package com.richard.fyoung.bom.platform;
```

- [ ] **Step 2: 创建 Prompt 模板**

与 V1 相同。

- [ ] **Step 3: 创建 HealthController**

与 V1 相同。

- [ ] **Step 4: 创建 Docker Compose**

```yaml
version: '3.8'
services:
  mysql:
    image: mysql:8.0
    environment:
      MYSQL_ROOT_PASSWORD: root
      MYSQL_DATABASE: customer_bom
    ports:
      - "3307:3306"
    volumes:
      - bom-mysql-data:/var/lib/mysql
    command: >
      --character-set-server=utf8mb4
      --collation-server=utf8mb4_unicode_ci
      --default-authentication-plugin=mysql_native_password

  redis:
    image: redis:7-alpine
    ports:
      - "6380:6379"

  minio:
    image: bitnami/minio:2024
    environment:
      MINIO_ROOT_USER: minioadmin
      MINIO_ROOT_PASSWORD: minioadmin
    ports:
      - "9001:9000"
      - "9002:9001"
    volumes:
      - bom-minio-data:/bitnami/minio/data

  # V3.2: 不再需要 PostgreSQL 容器（无物料镜像同步）

volumes:
  bom-mysql-data:
  bom-minio-data:
```

- [ ] **Step 5: 完整编译验证 & 提交**

---

## Self-Review Checklist

### V2 Architecture Alignment
- ✅ **编排器角色**：Agent 不自建匹配引擎，通过 `BomServiceClient` 调用现有服务
- ✅ **无物料镜像**：DDL 中不含 `bom_material_*` / `material_*` 表
- ✅ **包结构正确**：`client/` + `enhance/` 替代 `parsing/` + `normalize/` + `matching/` + `rules/` + `etl/`
- ✅ **现有服务追踪**：`bom_job` 表新增 `ext_job_id`/`ext_status`/`ext_result_synced`
- ✅ **行标识兼容**：`bom_match_candidate` / `bom_match_result` / `bom_param_extraction` 使用 `ext_row_id`

### Spec Coverage
- ✅ §2.2 部署架构 → Task 1 (pom), Task 9 (docker)
- ✅ §2.5 代码结构 → Task 9 (包结构)
- ✅ §2.6 数据职责 → Task 3+4 (Flyway，只有 Agent 自有表)
- ✅ §2.7 模块交互 → Task 2 (BomServiceClientConfig), Task 7 (BomServiceClient)
- ✅ §2.9 API 契约 → Task 7 (Client DTO 对应契约草案)
- ✅ §1.5.2 鉴权 → Task 2 (BomSecurityConfig)
- ✅ §1.5.3 多租户 → Task 2 (BomTenantProperties)

### V1→V2 Delta Summary

| 项 | V1 | V2 |
|----|----|----|
| Agent 角色 | 完整匹配引擎 | 编排器 + AI 增强层 |
| DDL 表数 | ~26 张 | ~17 张 |
| Flyway 迁移 | V1(14 表) + V2(12 表) | V1(11 表) + V2(6 表) |
| Entity DO | 14 个 | 11 个 |
| Mapper | 14 个 + 2 XML | 11 个 + 2 XML |
| 代码包 | 10 个 | 6 个 |
| Docker 容器 | MySQL + Redis + MinIO + PG | MySQL + Redis + MinIO |
| 新增组件 | — | `BomServiceClient` + `BomServiceClientConfig` |
