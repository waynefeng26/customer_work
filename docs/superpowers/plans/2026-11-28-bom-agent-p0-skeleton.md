# ~~BOM 转换 Agent P0 骨架 实施计划~~

> **⚠️ 已废弃（V1）**：本计划基于错误的架构假设（Agent 自建匹配引擎 + 物料镜像表）。V3.2 架构修正后确认 Agent 是编排器。
>
> **替代方案**：`docs/superpowers/plans/2026-11-28-bom-agent-p0-skeleton-v2.md`

---

# （以下为原 V1 计划内容，仅供参考，不应执行）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 创建 `customer-bom-server` Maven 模块骨架，包含完整的数据库迁移脚本、配置、Entity、Mapper 和空包结构，使模块能独立启动并通过基础测试。

**Architecture:** 新建 `customer-bom-server` 作为独立 Spring Boot 3.x MVC 服务（端口 8083），依赖 `customer-work-starter` 获得 Sa-Token / 多租户 / MinIO / 模型管理等基础设施。BOM 业务数据存储在独立的 MySQL `customer_bom` 库中，Flyway 管理迁移。所有表遵循 MySQL 8.0 语法，`utf8mb4_unicode_ci` 排序规则。

**Tech Stack:** Java 17, Spring Boot 3.2.5, Spring MVC, MyBatis-Plus 3.5.7, MySQL 8.0, Sa-Token, Flyway, Apache POI, Lombok

## Global Constraints

- Java 17，Spring Boot 3.2.5（与父 POM 一致）
- 包名 `com.richard.fyoung.bom`
- 所有建表语句必须显式 `COLLATE utf8mb4_unicode_ci`（项目编码规范）
- 新增业务表一律带 `tenant_id` 列（除物料镜像表和配置表外）
- BOM 服务使用 Spring MVC（非 WebFlux），因为匹配引擎是 CPU 密集的同步操作
- 迁移脚本里不要写库名前缀（项目编码规范）
- 物料镜像表和 L4 配置表加入 `TENANT_IGNORED_TABLES`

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
    <description>BOM 转换 Agent 运行面：五级匹配引擎、文件解析、审核工作簿、物料同步（Spring MVC）</description>

    <dependencies>
        <!-- 平台基础设施：Sa-Token/多租户/模型/中间件/Store SPI/MinIO -->
        <dependency>
            <groupId>io.github.richardfyoung</groupId>
            <artifactId>customer-work-starter</artifactId>
            <version>${project.version}</version>
        </dependency>
        <!-- Spring MVC（非 WebFlux）：匹配引擎是 CPU 密集的同步操作 -->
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
        <!-- Excel 处理 -->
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
 * BOM 转换 Agent 服务入口。
 * <p>独立 Spring Boot 进程（端口 8083），与 customer-admin-server 平级。
 * BOM 匹配涉及 CPU 密集的批量 SQL 与 LLM 调用，与 admin 控制面的请求特征差异大，故不混部。</p>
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

# Sa-Token 配置：与 admin 共享同一 Redis 实例，保持 tokenName/tokenStyle/isShare 一致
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

- [ ] **Step 5: 创建 application-dev.yml**

创建 `customer-bom-server/src/main/resources/application-dev.yml`:

```yaml
logging:
  level:
    com.richard.fyoung.bom: DEBUG
    org.mybatis: DEBUG
```

- [ ] **Step 6: 创建 application-prod.yml**

创建 `customer-bom-server/src/main/resources/application-prod.yml`:

```yaml
spring:
  flyway:
    enabled: false

logging:
  level:
    com.richard.fyoung.bom: INFO
```

- [ ] **Step 7: 创建基础启动测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/BomAgentApplicationTest.java`:

```java
package com.richard.fyoung.bom;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class BomAgentApplicationTest {

    @Test
    void contextLoads() {
        // 验证 Spring 上下文能正常加载
    }
}
```

创建 `customer-bom-server/src/test/resources/application-test.yml`:

```yaml
spring:
  datasource:
    url: jdbc:h2:mem:testdb;MODE=MYSQL;DB_CLOSE_DELAY=-1
    driver-class-name: org.h2.Driver
    username: sa
    password:
  flyway:
    enabled: false
  data:
    redis:
      host: localhost
      port: 6379

sa-token:
  token-name: satoken
  is-read-cookie: false
  is-read-header: true
```

- [ ] **Step 8: 验证编译**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

Expected: BUILD SUCCESS

- [ ] **Step 9: 提交**

```bash
git add customer-bom-server/ pom.xml
git commit -m "feat(bom): P0-T1 创建 customer-bom-server Maven 模块与启动类"
```

---

### Task 2: 配置类（DataSource / Sa-Token / 多租户 / Properties）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomProperties.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomTenantProperties.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomMybatisPlusConfig.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomSecurityConfig.java`

**Interfaces:**
- Consumes: `TenantInterceptors.build()` from starter, Sa-Token `SaInterceptor`
- Produces: `BomProperties` (BOM 业务配置), MyBatis 插件链（租户 + 分页）, Sa-Token 路由规则

- [ ] **Step 1: 创建 BomProperties**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomProperties.java`:

```java
package com.richard.fyoung.bom.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * BOM 转换 Agent 业务配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "bom")
public class BomProperties {

    /** 部门料号前缀映射：key = 部门代码（如 "2"），value = 料号前缀（如 "20"） */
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

    /** 单 sheet 最大行数 */
    private int maxSheetRows = 20000;

    /** 单 sheet 最大列数 */
    private int maxSheetColumns = 200;

    /** 是否启用参数匹配（第 4 级） */
    private boolean enableParamMatch = true;

    /** 是否启用交叉校验 */
    private boolean enableCrossCheck = true;

    /** 确定性匹配短路开关（默认关闭，与现有系统保持一致） */
    private boolean detShortCircuit = false;
}
```

- [ ] **Step 2: 创建 BomTenantProperties**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomTenantProperties.java`:

```java
package com.richard.fyoung.bom.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * BOM 服务的多租户配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "bom.tenant")
public class BomTenantProperties {

    /** 是否启用租户行级过滤 */
    private boolean enabled = true;

    /** 租户列名 */
    private String columnName = "tenant_id";

    /**
     * BOM 服务特有的租户忽略表。
     * <p>物料镜像表是全平台共享数据（无 tenant_id 列）；L4 配置表是物料域知识（不按租户隔离）。</p>
     */
    private List<String> ignoredTables = List.of(
        "bom_material_master",
        "bom_material_avl",
        "bom_customer_info",
        "bom_mpn_index",
        "bom_param_normalized",
        "bom_mpn_suffix_rule",
        "bom_mfr_alias",
        "bom_l4_match_profile",
        "bom_l4_hint",
        "bom_attr_unit_pair",
        "bom_value_alias",
        "material_mpn_norm",
        "material_param_norm"
    );
}
```

- [ ] **Step 3: 创建 BomMybatisPlusConfig**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomMybatisPlusConfig.java`:

```java
package com.richard.fyoung.bom.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.richard.fyoung.customerwork.safety.tenant.TenantInterceptors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * BOM 服务的 MyBatis-Plus 插件配置：租户行级过滤 + 分页。
 * <p>复用 starter 的 {@link TenantInterceptors} 构建器，与 admin 保持一致的忽略表口径基础上，
 * 追加 BOM 特有的物料镜像表和 L4 配置表。</p>
 */
@Slf4j
@Configuration
public class BomMybatisPlusConfig {

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor(BomTenantProperties tenantProperties) {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        if (tenantProperties.isEnabled()) {
            interceptor.addInnerInterceptor(
                TenantInterceptors.build(tenantProperties.getColumnName(), tenantProperties.getIgnoredTables()));
            log.info("bom tenant line filter enabled, column={}, extra-ignored={}",
                tenantProperties.getColumnName(), tenantProperties.getIgnoredTables().size());
        }
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}
```

- [ ] **Step 4: 创建 BomSecurityConfig**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/config/BomSecurityConfig.java`:

```java
package com.richard.fyoung.bom.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * BOM 服务的 Sa-Token 拦截器注册。
 * <p>所有 /api/bom/** 接口要求已登录。BOM 特有权限码（bom:create/bom:review/bom:admin）
 * 通过 @SaCheckPermission 在各 Controller 方法上校验。</p>
 */
@Configuration
public class BomSecurityConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handler -> StpUtil.checkLogin()))
            .addPathPatterns("/api/bom/**")
            .excludePathPatterns(
                "/actuator/**",
                "/swagger-ui/**",
                "/v3/api-docs/**");
    }
}
```

- [ ] **Step 5: 编译验证**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

Expected: BUILD SUCCESS

- [ ] **Step 6: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/config/
git commit -m "feat(bom): P0-T2 配置类 — BomProperties / 多租户 / MyBatis / Sa-Token"
```

---

### Task 3: Flyway 迁移 V1 — 核心业务表（MySQL 语法）

**Files:**
- Create: `customer-bom-server/src/main/resources/db/migration/V1__init_bom_core_tables.sql`

**Interfaces:**
- Consumes: 无
- Produces: MySQL 表 `bom_file`, `bom_job`, `bom_task`, `bom_job_source_row`, `bom_job_line`, `bom_match_key`, `bom_param_extraction`, `bom_match_candidate`, `bom_match_result`, `bom_review`, `bom_review_line`, `bom_match_history`, `bom_column_profile`, `bom_llm_call`

- [ ] **Step 1: 创建 V1 迁移脚本**

创建 `customer-bom-server/src/main/resources/db/migration/V1__init_bom_core_tables.sql`:

```sql
-- ============================================================
-- BOM 转换 Agent 核心业务表（MySQL 8.0）
-- 对应设计文档 §5.2，从 PostgreSQL 语法转换而来
-- ============================================================

-- 5.2.1 文件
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

-- 5.2.2 任务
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
  data_version     JSON DEFAULT NULL COMMENT '物料库同步时间',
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
  COMMENT='转换任务';

-- 5.2.3 任务队列
CREATE TABLE bom_task (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id      BIGINT NOT NULL,
  task_type   VARCHAR(24) NOT NULL COMMENT 'STEP / LLM_BATCH / NIGHTLY',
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

-- 5.2.4 源文件行
CREATE TABLE bom_job_source_row (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id     BIGINT NOT NULL,
  row_no     INT NOT NULL COMMENT '源文件中的行号（1 起）',
  raw        JSON NOT NULL COMMENT '{列字母: 单元格文本}',
  std        JSON DEFAULT NULL COMMENT '标准字段取值',
  extra      JSON DEFAULT NULL COMMENT '未映射到标准字段的列',
  skip_reason VARCHAR(64) DEFAULT NULL COMMENT '空行/小计行/表尾说明等',
  UNIQUE KEY uk_source_row (job_id, row_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='源文件行与标准行';

-- 5.2.5 整理行
CREATE TABLE bom_job_line (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id           BIGINT NOT NULL,
  line_no          INT NOT NULL,
  source_row_nos   JSON NOT NULL COMMENT '合并来源行号数组',
  tag_num          TEXT DEFAULT NULL,
  num              DECIMAL(18,4) DEFAULT NULL,
  unit             VARCHAR(16) DEFAULT NULL,
  cust_material_no VARCHAR(128) DEFAULT NULL,
  cust_material_name VARCHAR(255) DEFAULT NULL,
  description      TEXT DEFAULT NULL,
  wrapper          VARCHAR(128) DEFAULT NULL,
  material_rank    VARCHAR(16) DEFAULT NULL,
  board_type       VARCHAR(64) DEFAULT NULL,
  match_aml        TINYINT(1) NOT NULL DEFAULT 0,
  mfr_name         VARCHAR(255) DEFAULT NULL COMMENT '拆分后的一组',
  mpn              VARCHAR(255) DEFAULT NULL,
  mfr_group_no     INT NOT NULL DEFAULT 1 COMMENT '1=拆分时的主料组',
  key_id           BIGINT DEFAULT NULL,
  UNIQUE KEY uk_job_line (job_id, line_no),
  INDEX idx_line_key (job_id, key_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='整理行';

-- 5.2.6 匹配键
CREATE TABLE bom_match_key (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id           BIGINT NOT NULL,
  key_hash         CHAR(40) NOT NULL,
  cust_material_no VARCHAR(128) DEFAULT NULL,
  mpn_raw          VARCHAR(255) DEFAULT NULL,
  mpn_upper        VARCHAR(255) DEFAULT NULL,
  mpn_norm         VARCHAR(255) DEFAULT NULL,
  mfr_name         VARCHAR(255) DEFAULT NULL,
  description      TEXT DEFAULT NULL,
  wrapper          VARCHAR(128) DEFAULT NULL,
  cust_material_name VARCHAR(255) DEFAULT NULL,
  designator_prefix VARCHAR(16) DEFAULT NULL COMMENT '位号前导字母',
  material_rank    VARCHAR(16) DEFAULT NULL,
  match_aml        TINYINT(1) NOT NULL DEFAULT 0,
  det_level        VARCHAR(16) DEFAULT NULL COMMENT '命中的最高确定性级别',
  param_status     VARCHAR(24) DEFAULT NULL COMMENT 'PENDING / DONE / SKIPPED_NO_PROFILE / SKIPPED_NO_DESC / FAILED',
  line_count       INT NOT NULL,
  UNIQUE KEY uk_match_key (job_id, key_hash),
  INDEX idx_key_cust_no (job_id, cust_material_no),
  INDEX idx_key_mpn (job_id, mpn_upper)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='匹配键';

-- 5.2.7 L4 判定与参数抽取
CREATE TABLE bom_param_extraction (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id           BIGINT NOT NULL,
  key_id           BIGINT NOT NULL,
  purpose          VARCHAR(12) NOT NULL DEFAULT 'MATCH' COMMENT 'MATCH / CROSS_CHECK',
  level4_code      VARCHAR(16) DEFAULT NULL,
  l4_confidence    DECIMAL(4,3) DEFAULT NULL,
  raw_attrs        JSON DEFAULT NULL COMMENT 'LLM 原始输出',
  norm_attrs       JSON DEFAULT NULL COMMENT '归一化后的属性',
  missing_hard     JSON DEFAULT NULL COMMENT '缺失的硬约束属性数组',
  llm_call_id      BIGINT DEFAULT NULL,
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_param_key_purpose (key_id, purpose)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='L4 判定与参数抽取结果';

-- 5.2.8 候选（匹配键级）
CREATE TABLE bom_match_candidate (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id           BIGINT NOT NULL,
  key_id           BIGINT NOT NULL,
  material_code    VARCHAR(32) DEFAULT NULL COMMENT 'AVL 型号查不到时为空',
  source           VARCHAR(16) NOT NULL COMMENT 'HISTORY / MAPPING / MPN / MPN_EU / MPN_NORM / MPN_PREFIX / AVL / AVL_UNRESOLVED / PARAM / KEYWORD',
  source_detail    JSON DEFAULT NULL COMMENT '命中依据',
  base_score       DECIMAL(5,2) NOT NULL COMMENT '0~100',
  equiv_group      INT DEFAULT NULL COMMENT '参数匹配：等价组号',
  attr_diff        JSON DEFAULT NULL COMMENT '参数匹配：逐属性对照',
  llm_decision     VARCHAR(12) DEFAULT NULL COMMENT 'PICK / REJECT / null',
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  INDEX idx_cand_job_key (job_id, key_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='候选（匹配键级）';

-- 5.2.9 结果行（整理行级）
CREATE TABLE bom_match_result (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id           BIGINT NOT NULL,
  line_id          BIGINT NOT NULL,
  seq              INT NOT NULL COMMENT '同一整理行的第几个结果',
  material_code    VARCHAR(32) DEFAULT NULL,
  candidate_id     BIGINT DEFAULT NULL,
  source           VARCHAR(16) DEFAULT NULL,
  score            DECIMAL(5,2) DEFAULT NULL,
  major            VARCHAR(4) NOT NULL COMMENT 'MAIN / ALT',
  match_status     TINYINT NOT NULL COMMENT '0 未匹配 / 1 已匹配',
  risk_level       VARCHAR(8) NOT NULL COMMENT 'GREEN / YELLOW / ORANGE / RED / GRAY',
  reason_codes     JSON NOT NULL COMMENT '原因代码数组',
  reason_text      TEXT DEFAULT NULL,
  alt_candidates   JSON DEFAULT NULL COMMENT '前 3 候选摘要',
  filtered_out     JSON DEFAULT NULL COMMENT '被筛选排除的候选及规则',
  review_decision  VARCHAR(16) DEFAULT NULL COMMENT '审核后回填',
  final_material_code VARCHAR(32) DEFAULT NULL,
  UNIQUE KEY uk_result_line_seq (line_id, seq),
  INDEX idx_result_job_risk (job_id, risk_level)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='结果行';

-- 5.2.10 审核
CREATE TABLE bom_review (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id         BIGINT NOT NULL,
  upload_file_id BIGINT NOT NULL,
  reviewer_id    VARCHAR(64) NOT NULL,
  status         VARCHAR(12) NOT NULL COMMENT 'PROCESSING / ACCEPTED / PARTIAL / REJECTED',
  summary        JSON DEFAULT NULL COMMENT '确认/改选/指定/驳回/无效行数',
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

-- 5.2.11 历史沉淀
CREATE TABLE bom_match_history (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) NOT NULL,
  customer_code    VARCHAR(64) NOT NULL,
  rule_type        VARCHAR(16) NOT NULL COMMENT 'default / special',
  group_abbreviation VARCHAR(64) DEFAULT NULL,
  cust_material_no VARCHAR(128) DEFAULT NULL,
  mpn_norm         VARCHAR(255) DEFAULT NULL,
  desc_hash        CHAR(40) DEFAULT NULL COMMENT '描述+封装归一化后的哈希',
  level4_code      VARCHAR(16) DEFAULT NULL,
  material_code    VARCHAR(32) NOT NULL,
  decision         VARCHAR(16) NOT NULL COMMENT 'CONFIRM / PICK / SPECIFY',
  original_code    VARCHAR(32) DEFAULT NULL COMMENT '系统原推荐',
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

-- 5.2.12 客户列映射模板
CREATE TABLE bom_column_profile (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        VARCHAR(64) NOT NULL,
  customer_code    VARCHAR(64) NOT NULL,
  profile_name     VARCHAR(128) NOT NULL,
  header_signature CHAR(40) NOT NULL COMMENT '归一化表头序列的哈希',
  header_row_offset INT DEFAULT NULL COMMENT '表头相对首个非空行的位置',
  mapping          JSON NOT NULL COMMENT '{客户列标题: 标准字段 | "extra" | "ignore"}',
  auto_confirm     TINYINT(1) NOT NULL DEFAULT 0,
  source           VARCHAR(16) NOT NULL COMMENT 'AGENT / IMPORTED_FROM_BM',
  created_by       VARCHAR(64) NOT NULL,
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_profile_cust_sig (customer_code, header_signature)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='客户列映射模板';

-- 5.2.13 LLM 调用记录
CREATE TABLE bom_llm_call (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  job_id          BIGINT DEFAULT NULL,
  owner_id        VARCHAR(64) DEFAULT NULL,
  node            VARCHAR(24) NOT NULL COMMENT 'COLUMN_MAPPING / L4_PARAM / ADJUDICATE / EXPLAIN / OFFLINE_BACKFILL',
  model           VARCHAR(64) NOT NULL,
  prompt_version  VARCHAR(16) NOT NULL,
  batch_size      INT DEFAULT NULL,
  input_tokens    INT DEFAULT NULL,
  output_tokens   INT DEFAULT NULL,
  latency_ms      INT DEFAULT NULL,
  attempt         TINYINT NOT NULL,
  status          VARCHAR(12) NOT NULL COMMENT 'OK / SCHEMA_ERROR / TIMEOUT / API_ERROR',
  request_digest  JSON DEFAULT NULL COMMENT '输入摘要',
  response_text   TEXT DEFAULT NULL COMMENT '原始输出，保留 90 天',
  created_at      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  INDEX idx_llm_owner (owner_id, created_at),
  INDEX idx_llm_job (job_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='LLM 调用记录与计量';
```

- [ ] **Step 2: 验证迁移脚本语法**

手动在 MySQL 中执行脚本验证语法正确性，或通过测试用例验证。

- [ ] **Step 3: 提交**

```bash
git add customer-bom-server/src/main/resources/db/migration/V1__init_bom_core_tables.sql
git commit -m "feat(bom): P0-T3 Flyway V1 — 核心业务表（MySQL 语法）"
```

---

### Task 4: Flyway 迁移 V2 — 匹配配置表与物料镜像表

**Files:**
- Create: `customer-bom-server/src/main/resources/db/migration/V2__config_and_mirror_tables.sql`

**Interfaces:**
- Consumes: 无
- Produces: MySQL 表 `bom_l4_match_profile`, `bom_l4_hint`, `bom_attr_unit_pair`, `bom_value_alias`, `bom_mpn_suffix_rule`, `bom_mfr_alias`, `bom_material_master`, `bom_material_avl`, `bom_customer_info`, `bom_mpn_index`, `material_mpn_norm`, `material_param_norm`

- [ ] **Step 1: 创建 V2 迁移脚本**

创建 `customer-bom-server/src/main/resources/db/migration/V2__config_and_mirror_tables.sql`:

```sql
-- ============================================================
-- BOM 匹配配置表 + 物料镜像表（MySQL 8.0）
-- 对应设计文档 §5.3、§5.4、§2.6
-- 这些表不参与租户过滤（已加入 BomTenantProperties.ignoredTables）
-- ============================================================

-- §5.3 每个 L4 的参数匹配策略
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

-- 位号前缀 / 关键词 → L4 候选
CREATE TABLE bom_l4_hint (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  hint_type      VARCHAR(12) NOT NULL COMMENT 'PREFIX / KEYWORD',
  pattern        VARCHAR(128) NOT NULL COMMENT '前缀如 R；关键词为正则',
  level4_codes   JSON NOT NULL COMMENT 'L4 代码数组',
  priority       INT NOT NULL DEFAULT 100
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='位号前缀/关键词到 L4 候选映射';

-- 数值属性与单位属性配对
CREATE TABLE bom_attr_unit_pair (
  value_attr     VARCHAR(64) PRIMARY KEY COMMENT '如 capacity',
  unit_attr      VARCHAR(64) DEFAULT NULL COMMENT '如 unitOfCapacity；值内嵌单位时为空',
  quantity_kind  VARCHAR(16) NOT NULL COMMENT 'CAPACITANCE / RESISTANCE / VOLTAGE / ...',
  base_unit      VARCHAR(8) NOT NULL COMMENT 'F / Ω / V / A / W / H / Hz / mm / ℃'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='数值属性与单位属性配对';

-- 取值别名（文本型属性）
CREATE TABLE bom_value_alias (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  attribute_code VARCHAR(64) NOT NULL COMMENT '* 表示通用',
  level4_code    VARCHAR(16) DEFAULT NULL COMMENT '为空表示所有 L4',
  alias          VARCHAR(128) NOT NULL,
  canonical      VARCHAR(128) NOT NULL,
  UNIQUE KEY uk_alias (attribute_code, level4_code, alias)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='属性取值别名';

-- MPN 后缀规则
CREATE TABLE bom_mpn_suffix_rule (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  manufacturer_code VARCHAR(64) DEFAULT NULL COMMENT '为空表示通用',
  suffix_regex      VARCHAR(128) NOT NULL COMMENT '如 (-?TR|/TR|T/R|#PBF|-LF)$',
  note              VARCHAR(255) DEFAULT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='MPN 包装/后缀规则';

-- 制造商名称别名映射（BOM 侧维护的附加映射）
CREATE TABLE bom_mfr_alias (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  alias_name      VARCHAR(255) NOT NULL COMMENT '别名',
  canonical_name  VARCHAR(255) NOT NULL COMMENT '标准名',
  UNIQUE KEY uk_mfr_alias (alias_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='制造商名称别名映射';

-- ============================================================
-- 物料镜像表（夜间 ETL 从 PostgreSQL 同步，不走租户过滤）
-- ============================================================

-- 物料主数据镜像
CREATE TABLE bom_material_master (
  material_code     VARCHAR(32) PRIMARY KEY,
  material_name     VARCHAR(500) DEFAULT NULL,
  material_description TEXT DEFAULT NULL,
  manufacturer_name VARCHAR(255) DEFAULT NULL,
  manufacturer_code VARCHAR(64) DEFAULT NULL,
  mpn               VARCHAR(255) DEFAULT NULL,
  status            VARCHAR(8) DEFAULT NULL COMMENT 'AP / CA / YF / NA',
  loa_identification VARCHAR(16) DEFAULT NULL,
  level4_code       VARCHAR(16) DEFAULT NULL,
  preferred_flag    VARCHAR(32) DEFAULT NULL COMMENT '优选标识',
  avl_grade         VARCHAR(16) DEFAULT NULL COMMENT 'AVL 等级',
  sync_watermark    DATETIME(3) DEFAULT NULL COMMENT '最后成功同步时间',
  INDEX idx_mat_status (status),
  INDEX idx_mat_l4 (level4_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料主数据镜像（夜间 ETL）';

-- AVL 镜像
CREATE TABLE bom_material_avl (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  customer_no     VARCHAR(64) NOT NULL,
  part_number     VARCHAR(128) NOT NULL COMMENT '客户料号',
  mpn             VARCHAR(255) DEFAULT NULL,
  manufacturer_name VARCHAR(255) DEFAULT NULL,
  rule_type       VARCHAR(16) DEFAULT NULL,
  sync_watermark  DATETIME(3) DEFAULT NULL,
  INDEX idx_avl_part (part_number, customer_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='AVL 镜像（夜间 ETL）';

-- 客户信息镜像
CREATE TABLE bom_customer_info (
  customer_code    VARCHAR(64) PRIMARY KEY,
  customer_name    VARCHAR(255) DEFAULT NULL,
  rule_type        VARCHAR(16) DEFAULT NULL COMMENT 'default / special',
  group_abbreviation VARCHAR(64) DEFAULT NULL,
  sync_watermark   DATETIME(3) DEFAULT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='客户信息镜像（夜间 ETL）';

-- MPN 索引镜像
CREATE TABLE bom_mpn_index (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  customer_no     VARCHAR(64) NOT NULL,
  customer_item_number VARCHAR(128) NOT NULL,
  het_item_number VARCHAR(32) NOT NULL,
  rule_type       VARCHAR(16) DEFAULT NULL,
  sync_watermark  DATETIME(3) DEFAULT NULL,
  INDEX idx_mpn_idx_cust (customer_item_number, customer_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='编码映射镜像（夜间 ETL）';

-- §5.4 物料侧派生表（夜间任务刷新）

-- MPN 归一化索引
CREATE TABLE material_mpn_norm (
  material_code     VARCHAR(32) PRIMARY KEY,
  mpn_upper         VARCHAR(255) DEFAULT NULL,
  mpn_norm          VARCHAR(255) DEFAULT NULL,
  manufacturer_code VARCHAR(64) DEFAULT NULL,
  manufacturer_name VARCHAR(255) DEFAULT NULL,
  refreshed_at      DATETIME(3) NOT NULL,
  INDEX idx_mpn_upper (mpn_upper),
  INDEX idx_mpn_norm (mpn_norm)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料 MPN 归一化索引（夜间刷新）';

-- 物料归一化参数
CREATE TABLE material_param_norm (
  material_code  VARCHAR(32) NOT NULL,
  level4_code    VARCHAR(16) NOT NULL,
  attribute_code VARCHAR(64) NOT NULL COMMENT '逻辑属性（单位已并入数值属性）',
  norm_text      VARCHAR(255) DEFAULT NULL,
  norm_number    DECIMAL(30,12) DEFAULT NULL COMMENT '换算到基准单位',
  source         VARCHAR(12) NOT NULL COMMENT 'ATTR / DESC_PARSE / LLM_BACKFILL',
  PRIMARY KEY (material_code, attribute_code),
  INDEX idx_param_l4_attr_text (level4_code, attribute_code, norm_text),
  INDEX idx_param_l4_attr_num (level4_code, attribute_code, norm_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='物料归一化参数（夜间刷新）';
```

- [ ] **Step 2: 提交**

```bash
git add customer-bom-server/src/main/resources/db/migration/V2__config_and_mirror_tables.sql
git commit -m "feat(bom): P0-T4 Flyway V2 — 匹配配置表与物料镜像表"
```

---

### Task 5: 枚举与 Entity 类

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/JobStatus.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/MatchSource.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/RiskLevel.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/TaskType.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/TaskStatus.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/FilePurpose.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/ReviewDecision.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/LlmNode.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomFileDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomJobDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomTaskDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomJobSourceRowDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomJobLineDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomMatchKeyDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomMatchCandidateDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomMatchResultDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomMatchHistoryDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomColumnProfileDO.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomLlmCallDO.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/domain/enums/JobStatusTest.java`

**Interfaces:**
- Consumes: MyBatis-Plus `@TableName`, `@TableId`, `@TableField`
- Produces: 全部贫血 DO 类 + 业务枚举

- [ ] **Step 1: 创建枚举类**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/JobStatus.java`:

```java
package com.richard.fyoung.bom.domain.enums;

/**
 * 任务状态（对应设计文档 §4.1）。
 */
public enum JobStatus {
    CREATED,
    PARSING,
    PARSED,
    MAPPING,
    MAPPING_PENDING,
    NORMALIZING,
    MATCHING_DET,
    MATCHING_PARAM,
    ADJUDICATING,
    ASSEMBLING,
    REVIEW_READY,
    REVIEW_PROCESSING,
    COMPLETED,
    FAILED,
    CANCELLED;

    /** 是否为 worker 自动推进的步骤（非等待用户操作） */
    public boolean isWorkerStep() {
        return switch (this) {
            case PARSING, MAPPING, NORMALIZING, MATCHING_DET, MATCHING_PARAM,
                 ADJUDICATING, ASSEMBLING, REVIEW_PROCESSING -> true;
            default -> false;
        };
    }

    /** 是否为终态 */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/MatchSource.java`:

```java
package com.richard.fyoung.bom.domain.enums;

/**
 * 匹配来源（对应设计文档 §7.9 候选排序的来源优先级）。
 */
public enum MatchSource {
    HISTORY(1),
    MAPPING(2),
    MPN(3),
    MPN_EU(4),
    AVL(5),
    MPN_NORM(6),
    PARAM(7),
    MPN_PREFIX(8),
    AVL_UNRESOLVED(9),
    KEYWORD(10);

    private final int priority;

    MatchSource(int priority) {
        this.priority = priority;
    }

    public int getPriority() {
        return priority;
    }
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/RiskLevel.java`:

```java
package com.richard.fyoung.bom.domain.enums;

/**
 * 风险等级（对应设计文档 §7.10）。
 */
public enum RiskLevel {
    GREEN(1),
    YELLOW(2),
    ORANGE(3),
    RED(4),
    GRAY(5);

    private final int severity;

    RiskLevel(int severity) {
        this.severity = severity;
    }

    public int getSeverity() {
        return severity;
    }

    /** 取两个等级中更严重的 */
    public RiskLevel worse(RiskLevel other) {
        return this.severity >= other.severity ? this : other;
    }
}
```

创建其余枚举类（`TaskType`, `TaskStatus`, `FilePurpose`, `ReviewDecision`, `LlmNode`），每个类遵循同样的模式——简单枚举 + 必要的辅助方法。

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/TaskType.java`:

```java
package com.richard.fyoung.bom.domain.enums;

public enum TaskType {
    STEP, LLM_BATCH, NIGHTLY
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/TaskStatus.java`:

```java
package com.richard.fyoung.bom.domain.enums;

public enum TaskStatus {
    QUEUED, RUNNING, DONE, FAILED
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/FilePurpose.java`:

```java
package com.richard.fyoung.bom.domain.enums;

public enum FilePurpose {
    SOURCE, REVIEW_EXPORT, REVIEW_UPLOAD, FINAL_EXPORT
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/ReviewDecision.java`:

```java
package com.richard.fyoung.bom.domain.enums;

public enum ReviewDecision {
    CONFIRM, PICK_2, PICK_3, SPECIFY, REJECT, NONE
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/enums/LlmNode.java`:

```java
package com.richard.fyoung.bom.domain.enums;

public enum LlmNode {
    COLUMN_MAPPING, L4_PARAM, ADJUDICATE, EXPLAIN, OFFLINE_BACKFILL
}
```

- [ ] **Step 2: 创建核心 Entity 类**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomJobDO.java`:

```java
package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 转换任务（对应 bom_job 表）。
 */
@Data
@TableName("bom_job")
public class BomJobDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String jobUuid;
    private String tenantId;
    private String ownerId;
    private String ownerDept;
    private String customerCode;
    private String projectNo;
    private String bomType;
    private Long sourceFileId;
    private String sheetName;
    private Integer headerRow;
    private Integer dataStartRow;
    /** JSON: 确认后的列映射 */
    private String columnMapping;
    private Long profileId;
    /** JSON: 转换参数 */
    private String options;
    private String status;
    /** JSON: 当前步骤/批次/命中数 */
    private String progress;
    /** JSON: 各级命中/风险分布 */
    private String stats;
    /** JSON: 物料库同步时间 */
    private String dataVersion;
    /** JSON: LLM 节点版本与模型 */
    private String promptVersions;
    private String errorMessage;
    private Long reviewFileId;
    private Long finalFileId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomFileDO.java`:

```java
package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("bom_file")
public class BomFileDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String fileUuid;
    private String purpose;
    private String originalName;
    private String storagePath;
    private Long sizeBytes;
    private String sha256;
    private String uploadedBy;
    private LocalDateTime createdAt;
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/entity/BomTaskDO.java`:

```java
package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("bom_task")
public class BomTaskDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long jobId;
    private String taskType;
    private String step;
    private Integer batchNo;
    /** JSON */
    private String payload;
    private String status;
    private Integer priority;
    private Integer attempts;
    private LocalDateTime runAfter;
    private String lockedBy;
    private LocalDateTime lockedAt;
    private String lastError;
    private LocalDateTime createdAt;
}
```

以同样的模式创建其余 Entity 类（`BomJobSourceRowDO`, `BomJobLineDO`, `BomMatchKeyDO`, `BomMatchCandidateDO`, `BomMatchResultDO`, `BomMatchHistoryDO`, `BomColumnProfileDO`, `BomLlmCallDO`），每个类对应其数据库表的所有列。

- [ ] **Step 3: 创建枚举测试**

创建 `customer-bom-server/src/test/java/com/richard/fyoung/bom/domain/enums/JobStatusTest.java`:

```java
package com.richard.fyoung.bom.domain.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JobStatusTest {

    @Test
    void workerSteps_shouldBeCorrect() {
        assertTrue(JobStatus.PARSING.isWorkerStep());
        assertTrue(JobStatus.MATCHING_DET.isWorkerStep());
        assertFalse(JobStatus.CREATED.isWorkerStep());
        assertFalse(JobStatus.MAPPING_PENDING.isWorkerStep());
        assertFalse(JobStatus.REVIEW_READY.isWorkerStep());
    }

    @Test
    void terminalStates_shouldBeCorrect() {
        assertTrue(JobStatus.COMPLETED.isTerminal());
        assertTrue(JobStatus.FAILED.isTerminal());
        assertTrue(JobStatus.CANCELLED.isTerminal());
        assertFalse(JobStatus.CREATED.isTerminal());
        assertFalse(JobStatus.MATCHING_DET.isTerminal());
    }
}
```

- [ ] **Step 4: 运行测试**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server test -Dtest="JobStatusTest" -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true
```

Expected: 2 tests PASS

- [ ] **Step 5: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/domain/
git commit -m "feat(bom): P0-T5 枚举与 Entity 类"
```

---

### Task 6: Mapper 接口与空 XML

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomFileMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomJobMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomTaskMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomJobSourceRowMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomJobLineMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomMatchKeyMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomMatchCandidateMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomMatchResultMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomMatchHistoryMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomColumnProfileMapper.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomLlmCallMapper.java`
- Create: `customer-bom-server/src/main/resources/mapper/MatchingMapper.xml`
- Create: `customer-bom-server/src/main/resources/mapper/FilterMapper.xml`

**Interfaces:**
- Consumes: Entity 类（Task 5），MyBatis-Plus `BaseMapper<T>`
- Produces: 全部 Mapper 接口（CRUD）+ 空 XML（后续阶段填充复杂 SQL）

- [ ] **Step 1: 创建 Mapper 接口**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomJobMapper.java`:

```java
package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BomJobMapper extends BaseMapper<BomJobDO> {
}
```

以同样的模式创建所有 Mapper 接口（每个对应一个 Entity DO）。

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomFileMapper.java`:

```java
package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BomFileMapper extends BaseMapper<BomFileDO> {
}
```

以同样方式创建 `BomTaskMapper`, `BomJobSourceRowMapper`, `BomJobLineMapper`, `BomMatchKeyMapper`, `BomMatchCandidateMapper`, `BomMatchResultMapper`, `BomMatchHistoryMapper`, `BomColumnProfileMapper`, `BomLlmCallMapper`。

- [ ] **Step 2: 创建 Mapper XML 骨架**

创建 `customer-bom-server/src/main/resources/mapper/MatchingMapper.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="com.richard.fyoung.bom.mapper.BomMatchKeyMapper">

    <!-- 五级匹配批量 SQL（P2 阶段填充）-->

</mapper>
```

创建 `customer-bom-server/src/main/resources/mapper/FilterMapper.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="com.richard.fyoung.bom.mapper.BomMatchCandidateMapper">

    <!-- 筛选与排序 SQL（P2 阶段填充）-->

</mapper>
```

- [ ] **Step 3: 编译验证**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

Expected: BUILD SUCCESS

- [ ] **Step 4: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/
git add customer-bom-server/src/main/resources/mapper/
git commit -m "feat(bom): P0-T6 Mapper 接口与 XML 骨架"
```

---

### Task 7: REST Controller 骨架 + DTO + 统一响应

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/BomResponse.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/CreateJobRequest.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/JobDetailResponse.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/ConfirmMappingRequest.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/FileController.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/JobController.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/MappingController.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/ReviewController.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/GlobalExceptionHandler.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/BomErrorCode.java`

**Interfaces:**
- Consumes: Entity 类 (Task 5), DTO 类
- Produces: REST API 骨架（返回 501 Not Implemented），统一响应格式 `BomResponse<T>`

- [ ] **Step 1: 创建统一响应 + 错误码**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/BomResponse.java`:

```java
package com.richard.fyoung.bom.domain.dto;

import lombok.Data;

@Data
public class BomResponse<T> {

    private int code;
    private String message;
    private T data;

    public static <T> BomResponse<T> ok(T data) {
        BomResponse<T> r = new BomResponse<>();
        r.setCode(0);
        r.setMessage("ok");
        r.setData(data);
        return r;
    }

    public static <T> BomResponse<T> ok() {
        return ok(null);
    }

    public static <T> BomResponse<T> error(int code, String message) {
        BomResponse<T> r = new BomResponse<>();
        r.setCode(code);
        r.setMessage(message);
        return r;
    }

    public static <T> BomResponse<T> error(BomErrorCode errorCode) {
        return error(errorCode.getCode(), errorCode.getMessage());
    }
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/BomErrorCode.java`:

```java
package com.richard.fyoung.bom.domain.dto;

import lombok.Getter;

@Getter
public enum BomErrorCode {
    PARAM_INVALID(40001, "参数校验失败"),
    FILE_INVALID(40002, "文件格式不支持或超出限制"),
    MAPPING_INSUFFICIENT(40003, "列映射不满足最低要求"),
    REVIEW_INVALID(40004, "审核文件不属于该任务或结构不符"),
    UNAUTHORIZED(40101, "未登录或 token 失效"),
    FORBIDDEN(40301, "无权访问该任务"),
    STATUS_CONFLICT(40901, "任务状态不允许该操作"),
    QUOTA_EXCEEDED(42901, "超出并发任务数或 Token 额度"),
    INTERNAL_ERROR(50001, "内部错误"),
    LLM_UNAVAILABLE(50301, "LLM 服务不可用");

    private final int code;
    private final String message;

    BomErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
```

- [ ] **Step 2: 创建请求/响应 DTO**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/CreateJobRequest.java`:

```java
package com.richard.fyoung.bom.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

@Data
public class CreateJobRequest {

    @NotBlank
    private String fileUuid;

    @NotBlank
    private String customerCode;

    private String projectNo;

    private String bomType = "OEM";

    @NotNull
    private JobOptions options;

    @Data
    public static class JobOptions {
        private String dept = "2";
        private List<String> materialStatus = List.of("AP", "CA");
        private boolean excludeCustomerSupply = true;
        private boolean excludeLoa = true;
        private boolean amlMatchBrand = false;
        private int mergeTags = 1;
        private boolean enableParamMatch = true;
        private boolean enableCrossCheck = true;
    }
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/JobDetailResponse.java`:

```java
package com.richard.fyoung.bom.domain.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

@Data
public class JobDetailResponse {
    private String jobUuid;
    private String status;
    private Map<String, Object> progress;
    private Map<String, Object> stats;
    private String customerCode;
    private String projectNo;
    private String bomType;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/ConfirmMappingRequest.java`:

```java
package com.richard.fyoung.bom.domain.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Data
public class ConfirmMappingRequest {

    @NotNull
    private Integer headerRow;

    @NotNull
    private Integer dataStartRow;

    @NotNull
    private Map<String, String> mappings;

    private List<ManufacturerGroup> manufacturerGroups;

    private boolean saveProfile = false;
    private boolean autoConfirmNextTime = false;

    @Data
    public static class ManufacturerGroup {
        private int group;
        private String mfrColumn;
        private String mpnColumn;
    }
}
```

- [ ] **Step 3: 创建 Controller 骨架**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/JobController.java`:

```java
package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.domain.dto.CreateJobRequest;
import com.richard.fyoung.bom.domain.dto.JobDetailResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/bom/jobs")
public class JobController {

    @SaCheckPermission("bom:create")
    @PostMapping
    public BomResponse<Map<String, String>> createJob(@Valid @RequestBody CreateJobRequest request) {
        // P3 阶段实现
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping
    public BomResponse<List<JobDetailResponse>> listJobs(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping("/{jobUuid}")
    public BomResponse<JobDetailResponse> getJob(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @PostMapping("/{jobUuid}/cancel")
    public BomResponse<Void> cancelJob(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @PostMapping("/{jobUuid}/retry")
    public BomResponse<Void> retryJob(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/FileController.java`:

```java
package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequestMapping("/api/bom/files")
public class FileController {

    @SaCheckPermission("bom:create")
    @PostMapping
    public BomResponse<Map<String, String>> uploadFile(@RequestParam("file") MultipartFile file) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping("/{fileUuid}")
    public void downloadFile(@PathVariable String fileUuid) {
        // P3 阶段实现
    }
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/MappingController.java`:

```java
package com.richard.fyoung.bom.api;

import com.richard.fyoung.bom.domain.dto.BomResponse;
import com.richard.fyoung.bom.domain.dto.ConfirmMappingRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/bom/jobs/{jobUuid}")
public class MappingController {

    @GetMapping("/sheets")
    public BomResponse<Map<String, Object>> getSheets(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping("/mapping")
    public BomResponse<Map<String, Object>> getMapping(@PathVariable String jobUuid) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @PutMapping("/mapping")
    public BomResponse<Void> confirmMapping(@PathVariable String jobUuid,
                                            @Valid @RequestBody ConfirmMappingRequest request) {
        return BomResponse.error(50001, "Not implemented yet");
    }
}
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/ReviewController.java`:

```java
package com.richard.fyoung.bom.api;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequestMapping("/api/bom/jobs/{jobUuid}")
public class ReviewController {

    @GetMapping("/review-file")
    public void downloadReviewFile(@PathVariable String jobUuid) {
        // P5 阶段实现
    }

    @SaCheckPermission("bom:review")
    @PostMapping("/review")
    public BomResponse<Map<String, Object>> uploadReview(@PathVariable String jobUuid,
                                                         @RequestParam("file") MultipartFile file) {
        return BomResponse.error(50001, "Not implemented yet");
    }

    @GetMapping("/final-file")
    public void downloadFinalFile(@PathVariable String jobUuid) {
        // P5 阶段实现
    }
}
```

- [ ] **Step 4: 创建全局异常处理**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/GlobalExceptionHandler.java`:

```java
package com.richard.fyoung.bom.api;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import com.richard.fyoung.bom.domain.dto.BomErrorCode;
import com.richard.fyoung.bom.domain.dto.BomResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice(basePackages = "com.richard.fyoung.bom.api")
public class GlobalExceptionHandler {

    @ExceptionHandler(NotLoginException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public BomResponse<Void> handleNotLogin(NotLoginException e) {
        return BomResponse.error(BomErrorCode.UNAUTHORIZED);
    }

    @ExceptionHandler(NotPermissionException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public BomResponse<Void> handleNotPermission(NotPermissionException e) {
        return BomResponse.error(BomErrorCode.FORBIDDEN);
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public BomResponse<Void> handleValidation(Exception e) {
        return BomResponse.error(BomErrorCode.PARAM_INVALID);
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public BomResponse<Void> handleGeneral(Exception e) {
        log.error("unexpected error", e);
        return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
    }
}
```

- [ ] **Step 5: 编译验证**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

Expected: BUILD SUCCESS

- [ ] **Step 6: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/api/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/domain/dto/
git commit -m "feat(bom): P0-T7 REST Controller 骨架 + DTO + 统一响应 + 异常处理"
```

---

### Task 8: 空包结构 + Docker Compose + 健康检查端点

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/matching/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/rules/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/review/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/llm/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/etl/package-info.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/platform/package-info.java`
- Create: `customer-bom-server/src/main/resources/prompts/column_mapping/v1.md`
- Create: `customer-bom-server/src/main/resources/prompts/explain/v1.md`
- Create: `customer-bom-server/docker/docker-compose.dev.yml`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/HealthController.java`

**Interfaces:**
- Consumes: 无
- Produces: 完整的包结构、Prompt 模板文件、Docker 开发环境、`GET /health` 端点

- [ ] **Step 1: 创建 package-info.java 文件**

为每个空包创建 `package-info.java`，以确保 Git 跟踪目录结构。

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/package-info.java`:

```java
/** 任务编排：状态机、任务队列、Worker 调度（P3 阶段实现）。 */
package com.richard.fyoung.bom.pipeline;
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/package-info.java`:

```java
/** 文件解析：Excel/CSV 读取、列映射推断（P1 阶段实现）。 */
package com.richard.fyoung.bom.parsing;
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/package-info.java`:

```java
/** 行整理：合并/拆分/算用量/MPN 归一化（P1 阶段实现）。 */
package com.richard.fyoung.bom.normalize;
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/matching/package-info.java`:

```java
/** 五级匹配引擎：Level0~4 + 匹配编排（P2 阶段实现）。 */
package com.richard.fyoung.bom.matching;
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/rules/package-info.java`:

```java
/** 筛选与排序：候选筛选 F1~F9、六维排序、主替料、闸门、风险分级（P2 阶段实现）。 */
package com.richard.fyoung.bom.rules;
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/review/package-info.java`:

```java
/** 审核：工作簿导出/回收、审核结果落库、历史沉淀（P5 阶段实现）。 */
package com.richard.fyoung.bom.review;
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/llm/package-info.java`:

```java
/** LLM 节点：模型网关、列映射推断、风险说明（P4 阶段实现）。 */
package com.richard.fyoung.bom.llm;
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/etl/package-info.java`:

```java
/** 物料数据同步：PG → MySQL 镜像、夜间刷新派生表（P6 阶段实现）。 */
package com.richard.fyoung.bom.etl;
```

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/platform/package-info.java`:

```java
/** 平台集成：Admin Agent 注册、配置变更监听、成本上报（P6 阶段实现）。 */
package com.richard.fyoung.bom.platform;
```

- [ ] **Step 2: 创建 Prompt 模板文件**

创建 `customer-bom-server/src/main/resources/prompts/column_mapping/v1.md`:

```markdown
# Column Mapping v1

你是一个 BOM 文件列映射助手。给定一个 Excel 文件的表头和前几行数据样例，
你需要推断每一列对应的标准字段。

## 标准字段

{{target_fields}}

## 参考模板

{{reference_profiles}}

## 输入数据

表头候选行：{{header_candidates}}
数据预览：{{preview}}

## 输出要求

以 JSON 格式输出列映射结果。
```

创建 `customer-bom-server/src/main/resources/prompts/explain/v1.md`:

```markdown
# Risk Explanation v1

根据以下匹配结果的原因代码和关键差异，生成一句话中文说明。

原因代码：{{reason_codes}}
关键差异：{{key_differences}}

输出一句话，不超过 100 字。
```

- [ ] **Step 3: 创建 HealthController**

创建 `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/HealthController.java`:

```java
package com.richard.fyoung.bom.api;

import com.richard.fyoung.bom.domain.dto.BomResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * BOM Agent 健康检查端点（对应设计文档 §11.3）。
 * <p>与 Actuator /actuator/health 互补：本端点返回业务级健康信息，
 * 包括数据库连通性、物料数据时效等。</p>
 */
@RestController
public class HealthController {

    private final DataSource dataSource;

    public HealthController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @GetMapping("/health")
    public BomResponse<Map<String, Object>> health() {
        Map<String, Object> checks = new LinkedHashMap<>();
        checks.put("database", checkDatabase());
        checks.put("status", "healthy");
        return BomResponse.ok(checks);
    }

    private Map<String, Object> checkDatabase() {
        Map<String, Object> db = new LinkedHashMap<>();
        long start = System.currentTimeMillis();
        try (Connection conn = dataSource.getConnection()) {
            conn.isValid(3);
            db.put("status", "up");
            db.put("latency_ms", System.currentTimeMillis() - start);
        } catch (Exception e) {
            db.put("status", "down");
            db.put("error", e.getMessage());
        }
        return db;
    }
}
```

- [ ] **Step 4: 创建 Docker Compose**

创建 `customer-bom-server/docker/docker-compose.dev.yml`:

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

volumes:
  bom-mysql-data:
  bom-minio-data:
```

- [ ] **Step 5: 完整编译验证**

```bash
cd d:\workspace\customer_work
mvn -pl customer-bom-server -am compile -Dmaven.test.skip=true -Djacoco.skip=true
```

Expected: BUILD SUCCESS

- [ ] **Step 6: 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/parsing/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/normalize/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/matching/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/rules/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/review/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/llm/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/etl/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/platform/
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/api/HealthController.java
git add customer-bom-server/src/main/resources/prompts/
git add customer-bom-server/docker/
git commit -m "feat(bom): P0-T8 空包结构 + Prompt 模板 + Docker Compose + 健康检查"
```

---

## Self-Review Checklist

### Spec Coverage
- ✅ §2.3 模块依赖 → Task 1 (pom.xml)
- ✅ §2.4 技术选型 → Task 1 (pom.xml 依赖), Task 2 (配置)
- ✅ §2.5 代码结构 → Task 8 (包结构)
- ✅ §1.5.2 鉴权方案 → Task 2 (BomSecurityConfig)
- ✅ §1.5.3 多租户 → Task 2 (BomTenantProperties + BomMybatisPlusConfig)
- ✅ §5.1~5.4 表清单 → Task 3 + Task 4 (Flyway 迁移)
- ✅ §4.1 状态 → Task 5 (JobStatus 枚举)
- ✅ §9.1~9.4 接口 → Task 7 (Controller 骨架)
- ✅ §11.3 健康检查 → Task 8 (HealthController)
- ✅ §6.1 Prompt 版本 → Task 8 (prompts/ 目录)

### Placeholder Scan
- 无 TBD/TODO：Controller 方法返回 `BomResponse.error(50001, "Not implemented yet")` 是有意义的骨架响应
- Mapper XML 标记为后续阶段填充，注释说明了填充时间

### Type Consistency
- Entity 类的字段名与 DDL 列名通过 `map-underscore-to-camel-case: true` 自动映射
- 枚举名与数据库中的 VARCHAR 值一致（如 `CREATED`, `PARSING` 等）
- DTO 字段名与 §9.3 接口示例一致
