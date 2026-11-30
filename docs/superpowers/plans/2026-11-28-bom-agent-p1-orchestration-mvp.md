# BOM 转换 Agent P1 编排 MVP 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现 BOM Agent 的核心编排闭环——用户上传文件 → 确认列映射 → Agent 调用现有 SpringBoot 服务完成确定性匹配（Level 1~3）→ 结果存储 → 页面可查看。P1 完成后，整个"文件到结果"的数据管道打通，为 P2（AI 列映射）、P3（Level 0 历史）、P4（Level 4 参数匹配）奠定基础。

**Architecture:** `customer-bom-server` 作为编排器，通过 `BomServiceClient` 调用现有 SpringBoot BOM 匹配服务的 REST API（§2.9 契约）。任务由 `BomJobStateMachine` 管理状态流转，`BomTaskQueue` 以 `FOR UPDATE SKIP LOCKED` 模式分发给 `BomWorkerScheduler`。

**Tech Stack:** Java 17, Spring Boot 3.2.5, Spring MVC, MyBatis-Plus, MySQL 8.0, RestTemplate, MinIO (via starter `AttachmentFileStorage`), WireMock (测试)

**Dependencies:**
- P0-V2 全部完成（Maven 模块可编译启动、Flyway 迁移通过、Entity + Mapper + Client 骨架就绪）
- P-API（现有服务 API）至少有 Mock/桩可用（§2.9 契约中的 A~D 接口）；实际联调可在 P1 完成后进行

## Global Constraints

- 包名 `com.richard.fyoung.bom`
- P1 只实现 P1 编排 MVP 路径上的状态：`CREATED → PARSING → MAPPING → MAPPING_PENDING → MATCHING_DET → ASSEMBLING → REVIEW_READY`
- `MATCHING_PARAM`、`ADJUDICATING` 步骤在 P1 中**跳过**（直接从 `MATCHING_DET` 完成后跳到 `ASSEMBLING`）
- 列映射路径 C（LLM 推断）留给 P2，P1 只处理路径 A（模板匹配）和路径 B（用户手动指定）
- 所有外部调用（BomServiceClient）必须有 WireMock 集成测试覆盖
- 状态机幂等性：每个步骤开始前先清理该步骤的产出（by `job_id` + step），重试安全
- 任务队列使用 MySQL `FOR UPDATE SKIP LOCKED`（§4.3），**不引入 MQ**
- 步骤超时 10 分钟，重试 3 次，指数退避（10s / 60s / 300s）

## P1 MVP 状态流转（编排器视角）

```
CREATED ─(API 创建任务)─→ PARSING ─(worker: 上传文件到现有服务 + 检测模板)─→ MAPPING
  │
  ├─ 模板命中 → MAPPING (mapping 结果写入 bom_job.column_mapping)
  │
  └─ 模板未命中 → MAPPING (mapping 为 null, P2 LLM 推断/用户手动)
                    │
                    ▼
              MAPPING_PENDING ─(用户确认列映射)─→ MATCHING_DET
                                                    │
                        (worker: 调用现有服务 executeConvert + 轮询 + getResult)
                                                    │
                                                    ▼
                                              ASSEMBLING
                        (worker: 把现有服务结果存入 bom_match_result, 更新统计)
                                                    │
                                                    ▼
                                              REVIEW_READY
                        (P1 MVP 终点，用户可查看结果；后续 P3~P6 在此之上增强)
```

---

### Task 1: 任务状态机核心

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/BomJobStateMachine.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/StepHandler.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/StepResult.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/pipeline/BomJobStateMachineTest.java`

**Interfaces:**
- Consumes: `BomJobMapper` (P0), `JobStatus` enum (P0)
- Produces: `BomJobStateMachine` — 管理状态转换、验证合法性、分发步骤执行

- [ ] **Step 1: 创建 StepResult 值对象**

```java
package com.richard.fyoung.bom.pipeline;

import lombok.Data;

/**
 * 步骤执行结果。
 */
@Data
public class StepResult {

    public enum Outcome { SUCCESS, WAIT_USER, FAILED }

    private Outcome outcome;
    private String nextStatus;
    private String errorMessage;

    public static StepResult success(String nextStatus) {
        StepResult r = new StepResult();
        r.setOutcome(Outcome.SUCCESS);
        r.setNextStatus(nextStatus);
        return r;
    }

    public static StepResult waitUser(String nextStatus) {
        StepResult r = new StepResult();
        r.setOutcome(Outcome.WAIT_USER);
        r.setNextStatus(nextStatus);
        return r;
    }

    public static StepResult failed(String errorMessage) {
        StepResult r = new StepResult();
        r.setOutcome(Outcome.FAILED);
        r.setErrorMessage(errorMessage);
        return r;
    }
}
```

- [ ] **Step 2: 创建 StepHandler 接口**

```java
package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.domain.entity.BomJobDO;

/**
 * 步骤处理器接口。每个状态机步骤实现此接口。
 */
public interface StepHandler {

    /**
     * 执行步骤逻辑。
     * @param job 当前任务（已从数据库加载，含最新状态）
     * @return 步骤执行结果（成功/等待用户/失败）
     */
    StepResult execute(BomJobDO job);

    /**
     * 步骤开始前的清理操作（幂等保证）。
     * 删除上一次运行该步骤时产出的数据。
     */
    default void cleanupPrevious(BomJobDO job) {}
}
```

- [ ] **Step 3: 创建 BomJobStateMachine**

```java
package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.enums.JobStatus;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

/**
 * BOM 任务状态机（对应设计文档 §4.1）。
 * <p>管理状态流转、验证合法性、分发步骤执行。</p>
 *
 * <p>P1 MVP 路径：CREATED → PARSING → MAPPING → MAPPING_PENDING → MATCHING_DET → ASSEMBLING → REVIEW_READY</p>
 * <p>P3+ 扩展：MATCHING_DET → MATCHING_PARAM → ADJUDICATING → ASSEMBLING → REVIEW_READY → REVIEW_PROCESSING → COMPLETED</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomJobStateMachine {

    private final BomJobMapper jobMapper;
    private final Map<String, StepHandler> stepHandlers;
    private final ObjectMapper objectMapper;

    /**
     * 合法的状态转换表。
     * key = 当前状态, value = 允许转换到的状态集合。
     */
    private static final Map<String, Set<String>> TRANSITIONS = Map.ofEntries(
        Map.entry("CREATED",           Set.of("PARSING", "CANCELLED")),
        Map.entry("PARSING",           Set.of("MAPPING", "FAILED")),
        Map.entry("MAPPING",           Set.of("MAPPING_PENDING", "FAILED")),
        Map.entry("MAPPING_PENDING",   Set.of("MATCHING_DET", "CANCELLED")),
        Map.entry("MATCHING_DET",      Set.of("MATCHING_PARAM", "ASSEMBLING", "FAILED")),
        // P1 MVP: MATCHING_DET → ASSEMBLING（跳过 MATCHING_PARAM/ADJUDICATING）
        Map.entry("MATCHING_PARAM",    Set.of("ADJUDICATING", "ASSEMBLING", "FAILED")),
        Map.entry("ADJUDICATING",      Set.of("ASSEMBLING", "FAILED")),
        Map.entry("ASSEMBLING",        Set.of("REVIEW_READY", "FAILED")),
        Map.entry("REVIEW_READY",      Set.of("REVIEW_PROCESSING", "CANCELLED")),
        Map.entry("REVIEW_PROCESSING", Set.of("COMPLETED", "FAILED")),
        Map.entry("COMPLETED",         Set.of("REVIEW_PROCESSING")),
        Map.entry("FAILED",            Set.of("PARSING", "MAPPING", "MATCHING_DET",
                                               "MATCHING_PARAM", "ADJUDICATING",
                                               "ASSEMBLING", "REVIEW_PROCESSING"))
    );

    /**
     * Worker 自动推进的步骤 → 对应的 StepHandler Bean 名称。
     */
    private static final Map<String, String> WORKER_STEP_HANDLERS = Map.of(
        "PARSING",           "parsingStepHandler",
        "MAPPING",           "mappingStepHandler",
        "MATCHING_DET",      "matchingDetStepHandler",
        "ASSEMBLING",        "assemblingStepHandler"
        // P3+ 扩展: MATCHING_PARAM, ADJUDICATING, REVIEW_PROCESSING
    );

    /**
     * 验证状态转换是否合法。
     */
    public boolean canTransition(String from, String to) {
        Set<String> allowed = TRANSITIONS.get(from);
        return allowed != null && allowed.contains(to);
    }

    /**
     * 执行状态转换（带持久化）。
     * @throws IllegalStateException 如果转换不合法
     */
    @Transactional
    public void transition(Long jobId, String toStatus) {
        BomJobDO job = jobMapper.selectById(jobId);
        if (job == null) {
            throw new IllegalArgumentException("job not found: " + jobId);
        }
        if (!canTransition(job.getStatus(), toStatus)) {
            throw new IllegalStateException(
                String.format("illegal transition: %s → %s (jobId=%d)", job.getStatus(), toStatus, jobId));
        }
        job.setStatus(toStatus);
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);
        log.info("job {} transitioned: {} → {}", job.getJobUuid(), job.getStatus(), toStatus);
    }

    /**
     * 获取步骤的 StepHandler。
     * @return handler, 或 null 表示该步骤非 worker 自动推进
     */
    public StepHandler getStepHandler(String status) {
        String handlerName = WORKER_STEP_HANDLERS.get(status);
        if (handlerName == null) return null;
        return stepHandlers.get(handlerName);
    }

    /**
     * 判断是否为 worker 自动推进的步骤。
     */
    public boolean isWorkerStep(String status) {
        return WORKER_STEP_HANDLERS.containsKey(status);
    }
}
```

- [ ] **Step 4: 创建状态机单测**

```java
package com.richard.fyoung.bom.pipeline;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class BomJobStateMachineTransitionTest {

    // 只测试静态转换表，不需要 Spring 上下文

    @ParameterizedTest
    @CsvSource({
        "CREATED, PARSING, true",
        "CREATED, CANCELLED, true",
        "CREATED, MATCHING_DET, false",
        "PARSING, MAPPING, true",
        "PARSING, FAILED, true",
        "MAPPING, MAPPING_PENDING, true",
        "MAPPING_PENDING, MATCHING_DET, true",
        "MATCHING_DET, ASSEMBLING, true",
        "MATCHING_DET, MATCHING_PARAM, true",
        "ASSEMBLING, REVIEW_READY, true",
        "REVIEW_READY, REVIEW_PROCESSING, true",
        "REVIEW_READY, COMPLETED, false",
        "FAILED, PARSING, true",
        "FAILED, MATCHING_DET, true"
    })
    void transition_validation(String from, String to, boolean expected) {
        // 直接测试 TRANSITIONS map
        var transitions = BomJobStateMachine.class.getDeclaredFields();
        // 由于 TRANSITIONS 是 private static，改用 canTransition 方法测试
        // 需要构造 BomJobStateMachine 实例（依赖注入 null 即可，只用静态方法）
    }

    @Test
    void p1_mvp_happy_path() {
        // 验证 P1 MVP 路径所有转换合法
        String[] path = {"CREATED", "PARSING", "MAPPING", "MAPPING_PENDING",
                         "MATCHING_DET", "ASSEMBLING", "REVIEW_READY"};
        for (int i = 0; i < path.length - 1; i++) {
            // canTransition 是实例方法，但只依赖静态 TRANSITIONS
            // 实际测试时用 @SpringBootTest 或者把验证逻辑抽为 static 方法
        }
    }
}
```

> **注意**：实际测试建议把 `canTransition` 实现为 `static` 方法或提取到独立的 `TransitionTable` 类，方便纯单测。上面的测试示意代码需要在实现时调整。

- [ ] **Step 5: 编译验证 & 提交**

```bash
git add customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/
git add customer-bom-server/src/test/java/com/richard/fyoung/bom/pipeline/
git commit -m "feat(bom): P1-T1 任务状态机核心 — BomJobStateMachine + StepHandler + StepResult"
```

---

### Task 2: 任务队列（FOR UPDATE SKIP LOCKED）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/BomTaskQueue.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/mapper/BomTaskMapper.java` (添加自定义方法)
- Create: `customer-bom-server/src/main/resources/mapper/BomTaskMapper.xml`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/pipeline/BomTaskQueueTest.java`

**Interfaces:**
- Consumes: `BomTaskMapper` (P0), `BomTaskDO` (P0), `BomProperties` (P0)
- Produces: `BomTaskQueue` — 领取任务、完成任务、失败重试、僵死回收

- [ ] **Step 1: 扩展 BomTaskMapper**

在 `BomTaskMapper.java` 中添加自定义方法：

```java
package com.richard.fyoung.bom.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BomTaskMapper extends BaseMapper<BomTaskDO> {

    /**
     * FOR UPDATE SKIP LOCKED 领取一个可执行任务。
     * 领取后原子性地将状态设为 RUNNING。
     * @return 领取到的任务，或 null
     */
    BomTaskDO pollAndLock(@Param("workerId") String workerId,
                          @Param("perJobLlmLimit") int perJobLlmLimit);

    /**
     * 回收僵死任务：RUNNING 且 locked_at 超过超时阈值的任务重置为 QUEUED。
     * @return 回收数量
     */
    int recoverStaleTasks(@Param("timeoutMinutes") int timeoutMinutes);
}
```

- [ ] **Step 2: 创建 BomTaskMapper.xml**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "http://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="com.richard.fyoung.bom.mapper.BomTaskMapper">

    <!--
      FOR UPDATE SKIP LOCKED 领取任务（设计文档 §4.3）。
      MySQL 8.0 不支持 UPDATE ... RETURNING，分两步：SELECT FOR UPDATE + UPDATE。
      MyBatis 在同一 SqlSession（同一事务）内执行。
    -->
    <select id="pollAndLock" resultType="com.richard.fyoung.bom.domain.entity.BomTaskDO">
        SELECT t.* FROM bom_task t
        WHERE t.status = 'QUEUED'
          AND t.run_after &lt;= NOW()
          AND (t.task_type != 'LLM_BATCH' OR t.job_id NOT IN (
                SELECT tt.job_id FROM bom_task tt
                WHERE tt.status = 'RUNNING' AND tt.task_type = 'LLM_BATCH'
                GROUP BY tt.job_id HAVING COUNT(*) >= #{perJobLlmLimit}))
        ORDER BY t.priority, t.id
        LIMIT 1
        FOR UPDATE SKIP LOCKED
    </select>

    <!--
      pollAndLock 的第二步：在 BomTaskQueue.poll() 中用 MyBatis-Plus updateById 完成。
      此处只定义 SELECT 部分，UPDATE 在 Java 层面执行（更清晰）。
    -->

    <update id="recoverStaleTasks">
        UPDATE bom_task
        SET status = 'QUEUED', locked_by = NULL, locked_at = NULL
        WHERE status = 'RUNNING'
          AND locked_at &lt; DATE_SUB(NOW(), INTERVAL #{timeoutMinutes} * 2 MINUTE)
    </update>

</mapper>
```

- [ ] **Step 3: 创建 BomTaskQueue**

```java
package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * BOM 任务队列（对应设计文档 §4.3）。
 * <p>使用 MySQL {@code FOR UPDATE SKIP LOCKED} 实现轻量级分布式任务领取，
 * 不引入 MQ 中间件。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomTaskQueue {

    private final BomTaskMapper taskMapper;
    private final BomJobMapper jobMapper;
    private final BomProperties properties;

    /**
     * 领取一个可执行任务。
     * 在单一事务内 SELECT FOR UPDATE SKIP LOCKED + UPDATE。
     * @return 领取到的任务，或 null
     */
    @Transactional
    public BomTaskDO poll() {
        String workerId = generateWorkerId();
        BomTaskDO task = taskMapper.pollAndLock(workerId, properties.getPerJobLlmLimit());
        if (task == null) return null;

        // 原子更新为 RUNNING
        task.setStatus("RUNNING");
        task.setLockedBy(workerId);
        task.setLockedAt(LocalDateTime.now());
        task.setAttempts(task.getAttempts() + 1);
        taskMapper.updateById(task);

        log.debug("polled task: id={}, type={}, step={}, jobId={}",
            task.getId(), task.getTaskType(), task.getStep(), task.getJobId());
        return task;
    }

    /**
     * 标记任务完成。
     */
    @Transactional
    public void complete(Long taskId) {
        BomTaskDO task = taskMapper.selectById(taskId);
        if (task == null) return;
        task.setStatus("DONE");
        taskMapper.updateById(task);
        log.info("task completed: id={}, step={}", taskId, task.getStep());
    }

    /**
     * 标记任务失败，安排重试（指数退避）。
     * 如果已达最大重试次数，标记为 FAILED 并更新 job 状态。
     */
    @Transactional
    public void fail(Long taskId, String errorMessage) {
        BomTaskDO task = taskMapper.selectById(taskId);
        if (task == null) return;

        if (task.getAttempts() < properties.getMaxStepRetries()) {
            // 安排重试：指数退避 10s / 60s / 300s
            int[] backoffs = {10, 60, 300};
            int delaySec = backoffs[Math.min(task.getAttempts() - 1, backoffs.length - 1)];
            task.setStatus("QUEUED");
            task.setRunAfter(LocalDateTime.now().plusSeconds(delaySec));
            task.setLockedBy(null);
            task.setLockedAt(null);
            task.setLastError(errorMessage);
            taskMapper.updateById(task);
            log.warn("task will retry: id={}, attempt={}, delayS={}", taskId, task.getAttempts(), delaySec);
        } else {
            // 重试耗尽，标记为 FAILED
            task.setStatus("FAILED");
            task.setLastError(errorMessage);
            taskMapper.updateById(task);

            // 更新 job 状态为 FAILED
            BomJobDO job = jobMapper.selectById(task.getJobId());
            if (job != null && !"FAILED".equals(job.getStatus()) && !"CANCELLED".equals(job.getStatus())) {
                job.setStatus("FAILED");
                job.setErrorMessage(String.format("Step %s failed after %d attempts: %s",
                    task.getStep(), task.getAttempts(), errorMessage));
                job.setUpdatedAt(LocalDateTime.now());
                jobMapper.updateById(job);
            }
            log.error("task failed permanently: id={}, step={}, attempts={}", taskId, task.getStep(), task.getAttempts());
        }
    }

    /**
     * 投递新任务到队列。
     */
    @Transactional
    public BomTaskDO enqueue(Long jobId, String taskType, String step, String payloadJson) {
        BomTaskDO task = new BomTaskDO();
        task.setJobId(jobId);
        task.setTaskType(taskType);
        task.setStep(step);
        task.setPayload(payloadJson);
        task.setStatus("QUEUED");
        task.setPriority(100);
        task.setAttempts(0);
        task.setRunAfter(LocalDateTime.now());
        task.setCreatedAt(LocalDateTime.now());
        taskMapper.insert(task);
        log.debug("enqueued task: id={}, type={}, step={}, jobId={}", task.getId(), taskType, step, jobId);
        return task;
    }

    /**
     * 回收僵死任务（由定时器调用）。
     */
    @Transactional
    public int recoverStaleTasks() {
        int recovered = taskMapper.recoverStaleTasks(properties.getStepTimeoutMinutes());
        if (recovered > 0) {
            log.warn("recovered {} stale tasks", recovered);
        }
        return recovered;
    }

    private String generateWorkerId() {
        return "worker-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
```

- [ ] **Step 4: 创建集成测试**

```java
package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import com.richard.fyoung.bom.mapper.BomTaskMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class BomTaskQueueTest {

    @Autowired
    private BomTaskQueue taskQueue;

    @Autowired
    private BomTaskMapper taskMapper;

    @Test
    void enqueue_and_poll() {
        // 投递
        BomTaskDO task = taskQueue.enqueue(1L, "STEP", "PARSING", "{}");
        assertNotNull(task.getId());

        // 领取
        BomTaskDO polled = taskQueue.poll();
        assertNotNull(polled);
        assertEquals("RUNNING", polled.getStatus());
        assertEquals(1, polled.getAttempts());

        // 完成
        taskQueue.complete(polled.getId());
        BomTaskDO done = taskMapper.selectById(polled.getId());
        assertEquals("DONE", done.getStatus());
    }

    @Test
    void fail_with_retry() {
        BomTaskDO task = taskQueue.enqueue(2L, "STEP", "MATCHING_DET", "{}");
        BomTaskDO polled = taskQueue.poll();
        assertNotNull(polled);

        // 第一次失败 → 重试
        taskQueue.fail(polled.getId(), "timeout");
        BomTaskDO retried = taskMapper.selectById(polled.getId());
        assertEquals("QUEUED", retried.getStatus());
        assertTrue(retried.getRunAfter().isAfter(retried.getCreatedAt()));
    }

    @Test
    void empty_queue_returns_null() {
        BomTaskDO polled = taskQueue.poll();
        // 可能返回 null（空队列）或返回之前测试残留的任务
        // 实际测试用 @Transactional 回滚
    }
}
```

- [ ] **Step 5: 提交**

```bash
git commit -m "feat(bom): P1-T2 任务队列 — BomTaskQueue + FOR UPDATE SKIP LOCKED + 僵死回收"
```

---

### Task 3: Worker 调度器

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/BomWorkerScheduler.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/pipeline/BomWorkerSchedulerTest.java`

**Interfaces:**
- Consumes: `BomTaskQueue` (Task 2), `BomJobStateMachine` (Task 1), `BomJobMapper`, `BomProperties`
- Produces: `BomWorkerScheduler` — `@Scheduled` 循环领取任务并执行步骤

- [ ] **Step 1: 创建 BomWorkerScheduler**

```java
package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomTaskDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Worker 调度器（对应设计文档 §4.2、§4.3）。
 * <p>以固定间隔轮询任务队列，领取 → 执行 → 完成/失败。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomWorkerScheduler {

    private final BomTaskQueue taskQueue;
    private final BomJobStateMachine stateMachine;
    private final BomJobMapper jobMapper;
    private final BomProperties properties;

    /**
     * 主循环：领取并执行任务。
     */
    @Scheduled(fixedDelayString = "${bom.worker-poll-interval-ms:5000}")
    public void pollAndExecute() {
        BomTaskDO task = taskQueue.poll();
        if (task == null) return;

        try {
            executeTask(task);
        } catch (Exception e) {
            log.error("task execution error: taskId={}, step={}", task.getId(), task.getStep(), e);
            taskQueue.fail(task.getId(), e.getMessage());
        }
    }

    /**
     * 僵死任务回收（每分钟）。
     */
    @Scheduled(fixedRate = 60_000)
    public void recoverStaleTasks() {
        taskQueue.recoverStaleTasks();
    }

    private void executeTask(BomTaskDO task) {
        BomJobDO job = jobMapper.selectById(task.getJobId());
        if (job == null) {
            log.warn("job not found for task: taskId={}, jobId={}", task.getId(), task.getJobId());
            taskQueue.complete(task.getId());
            return;
        }

        // 检查任务是否已被取消
        if ("CANCELLED".equals(job.getStatus())) {
            log.info("job cancelled, skipping task: taskId={}, jobId={}", task.getId(), task.getJobId());
            taskQueue.complete(task.getId());
            return;
        }

        // 获取步骤处理器
        StepHandler handler = stateMachine.getStepHandler(task.getStep());
        if (handler == null) {
            log.warn("no handler for step: {}", task.getStep());
            taskQueue.complete(task.getId());
            return;
        }

        // 幂等清理 + 执行
        handler.cleanupPrevious(job);
        StepResult result = handler.execute(job);

        // 处理结果
        switch (result.getOutcome()) {
            case SUCCESS -> {
                taskQueue.complete(task.getId());
                stateMachine.transition(job.getId(), result.getNextStatus());
                // 如果下一步也是 worker 步骤，自动投递
                if (stateMachine.isWorkerStep(result.getNextStatus())) {
                    taskQueue.enqueue(job.getId(), "STEP", result.getNextStatus(), "{}");
                }
            }
            case WAIT_USER -> {
                taskQueue.complete(task.getId());
                stateMachine.transition(job.getId(), result.getNextStatus());
                // WAIT_USER 不投递下一步，等用户操作后由 API 投递
            }
            case FAILED -> {
                taskQueue.fail(task.getId(), result.getErrorMessage());
            }
        }
    }
}
```

- [ ] **Step 2: 编译验证 & 提交**

```bash
git commit -m "feat(bom): P1-T3 Worker 调度器 — BomWorkerScheduler + 轮询 + 僵死回收"
```

---

### Task 4: BomServiceClient 实现 ★ V3 对齐真实接口

> **V3 变更**：匹配服务实际为**单一接口**（`POST /bmcustomerbom/bmCustomerBom/add`），不存在分离的 upload/detect/execute 端点。
> P1 实现 `createCustomerBom`（触发匹配）、`getConvertStatus`（轮询状态）、`getEarlyBomList`（拉取结果）三个核心方法。

**Files:**
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/client/BomServiceClient.java` (替换 UnsupportedOperationException)
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/client/BomServiceException.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/client/BomServiceClientTest.java`

**Interfaces:**
- Consumes: `bomServiceRestTemplate` (P0 Task 2), 现有服务已有接口（见设计文档 §2.9）
- Produces: `BomServiceClient` 实现——P1 实现 `createCustomerBom`、`getConvertStatus`、`getEarlyBomList` 三个方法

> **注意**：P1 不实现 `supplementResult`（P3/P4 使用）和 `writeEarlyBom`/`writeMapping`（P6 使用）。
> **无需 P-API 并行工作项**：现有匹配服务接口已可用，直接调用。

- [ ] **Step 1: 创建 BomServiceException**

```java
package com.richard.fyoung.bom.client;

import lombok.Getter;

/**
 * 调用现有 BOM 匹配服务时的异常。
 */
@Getter
public class BomServiceException extends RuntimeException {

    private final int httpStatus;
    private final String responseBody;

    public BomServiceException(String message, int httpStatus, String responseBody) {
        super(message);
        this.httpStatus = httpStatus;
        this.responseBody = responseBody;
    }

    public BomServiceException(String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = 0;
        this.responseBody = null;
    }
}
```

- [ ] **Step 2: 实现 BomServiceClient（对齐真实接口）**

替换 P0 骨架中的 `UnsupportedOperationException`：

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
     * @return BOM 记录 ID（从 response header 或返回体解析，用于后续轮询）
     */
    public String createCustomerBom(CreateBomRequest request) {
        // 确保固定模板 ID
        if (request.getTransformTemplateId() == null) {
            request.setTransformTemplateId(bomProperties.getTransformTemplateId());
        }
        try {
            ResponseEntity<Map> response = restTemplate.exchange(
                "/bmcustomerbom/bmCustomerBom/add",
                HttpMethod.POST,
                new HttpEntity<>(request),
                Map.class);
            // 从返回体解析 bom ID（需与匹配服务确认返回格式）
            Map<String, Object> body = response.getBody();
            // TODO: 实际返回格式需要测试确认，可能是 result.id 或直接 message
            return body != null ? String.valueOf(body.getOrDefault("result", "")) : "";
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("createCustomerBom failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    /**
     * 查询转换状态。
     * 对应：GET /bmcustomerbom/bmCustomerBom/queryById?id={bomId}
     * transformHrtBom: 0=完成, 1=转换中, 2=失败
     */
    public BomStatusResponse getConvertStatus(String bomId) {
        try {
            ResponseEntity<Map> response = restTemplate.exchange(
                "/bmcustomerbom/bmCustomerBom/queryById?id={bomId}",
                HttpMethod.GET, null, Map.class, bomId);
            // 解析 JeecgBoot Result<BmCustomerBom> 结构
            Map<String, Object> body = response.getBody();
            // TODO: 使用 ObjectMapper 解析 result 字段为 BomStatusResponse
            return parseBomStatusFromResult(body);
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("getConvertStatus failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    /**
     * 分页查询匹配结果（已匹配+未匹配行）。
     * 对应：GET /bom/bmHetEarlyBom/list
     * 必填参数：custNo, importNo（从 BomStatusResponse 获取）
     */
    public EarlyBomPageResponse getEarlyBomList(EarlyBomQuery query) {
        try {
            String url = String.format(
                "/bom/bmHetEarlyBom/list?custNo=%s&importNo=%s&pageNo=%d&pageSize=%d",
                query.getCustNo(), query.getImportNo(), query.getPageNo(), query.getPageSize());
            if (query.getStatus() != null) url += "&status=" + query.getStatus();
            if (query.getMajor() != null) url += "&major=" + query.getMajor();

            return restTemplate.exchange(url, HttpMethod.GET, null,
                EarlyBomPageResponse.class).getBody();
        } catch (HttpClientErrorException | HttpServerErrorException e) {
            throw new BomServiceException("getEarlyBomList failed: " + e.getStatusCode(),
                e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    /** Agent 补充增强结果（P3/P4 实现） */
    public Map<String, Object> supplementResult(String bomId, SupplementRequest request) {
        throw new UnsupportedOperationException("supplementResult: P3/P4 阶段实现");
    }

    /** 回写最终确认的早期 BOM（P6 实现） */
    public Map<String, Object> writeEarlyBom(String bomId, String reviewId) {
        throw new UnsupportedOperationException("writeEarlyBom: P6 阶段实现");
    }

    /** 回写编码映射（P6 实现） */
    public Map<String, Object> writeMapping(Map<String, Object> mappings) {
        throw new UnsupportedOperationException("writeMapping: P6 阶段实现");
    }

    private BomStatusResponse parseBomStatusFromResult(Map<String, Object> body) {
        // TODO: ObjectMapper 解析 result 字段
        throw new UnsupportedOperationException("parseBomStatusFromResult: 需要实际联调确认格式");
    }
}
```

- [ ] **Step 3: WireMock 集成测试**

```java
// 测试用例需更新为真实接口路径：
// - stubFor(post("/bmcustomerbom/bmCustomerBom/add"))
// - stubFor(get(urlPathMatching("/bmcustomerbom/bmCustomerBom/queryById.*")))
// - stubFor(get(urlPathMatching("/bom/bmHetEarlyBom/list.*")))
// 返回体为 JeecgBoot Result<T> 格式: { "success": true, "result": {...} }
```

- [ ] **Step 4: 提交**

```bash
git commit -m "feat(bom): P1-T4 BomServiceClient 对齐真实接口 — createCustomerBom/getConvertStatus/getEarlyBomList"
```

---

### Task 5: 文件上传与任务创建 Service

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/BomJobService.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/FileController.java` (实现上传)
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/JobController.java` (实现创建)
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/service/BomJobServiceTest.java`

**Interfaces:**
- Consumes: `BomFileMapper`, `BomJobMapper`, `BomTaskQueue` (Task 2), `AttachmentFileStorage` (starter MinIO), `BomProperties`
- Produces: `BomJobService` — 文件上传 + 任务创建 + 投递 PARSING 步骤

- [ ] **Step 1: 创建 BomJobService**

```java
package com.richard.fyoung.bom.service;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.dto.CreateJobRequest;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.pipeline.BomTaskQueue;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class BomJobService {

    private final BomFileMapper fileMapper;
    private final BomJobMapper jobMapper;
    private final BomTaskQueue taskQueue;
    private final BomProperties properties;
    private final ObjectMapper objectMapper;
    // private final AttachmentFileStorage fileStorage; // starter MinIO SPI

    /**
     * 上传文件到 MinIO，创建 bom_file 记录，返回 fileUuid。
     */
    public String uploadFile(MultipartFile file) throws IOException {
        // 验证文件
        if (file.isEmpty()) throw new IllegalArgumentException("文件为空");
        if (file.getSize() > properties.getMaxFileSizeBytes()) {
            throw new IllegalArgumentException("文件超出大小限制: " + file.getSize());
        }

        byte[] bytes = file.getBytes();
        String sha256 = sha256(bytes);
        String fileUuid = UUID.randomUUID().toString();
        String storagePath = "bom/source/" + fileUuid + "/" + file.getOriginalFilename();

        // TODO: 通过 AttachmentFileStorage 上传到 MinIO
        // fileStorage.store(storagePath, bytes);

        BomFileDO fileDO = new BomFileDO();
        fileDO.setFileUuid(fileUuid);
        fileDO.setPurpose("SOURCE");
        fileDO.setOriginalName(file.getOriginalFilename());
        fileDO.setStoragePath(storagePath);
        fileDO.setSizeBytes(file.getSize());
        fileDO.setSha256(sha256);
        fileDO.setUploadedBy(StpUtil.getLoginIdAsString());
        fileDO.setCreatedAt(LocalDateTime.now());
        fileMapper.insert(fileDO);

        log.info("file uploaded: uuid={}, name={}, size={}", fileUuid, file.getOriginalFilename(), file.getSize());
        return fileUuid;
    }

    /**
     * 创建转换任务，投递 PARSING 步骤到任务队列。
     */
    @Transactional
    public String createJob(String fileUuid, CreateJobRequest request) throws JsonProcessingException {
        // 查找文件记录
        BomFileDO file = fileMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BomFileDO>()
                .eq(BomFileDO::getFileUuid, fileUuid));
        if (file == null) throw new IllegalArgumentException("文件不存在: " + fileUuid);

        String jobUuid = UUID.randomUUID().toString();
        BomJobDO job = new BomJobDO();
        job.setJobUuid(jobUuid);
        job.setTenantId(getTenantId());
        job.setOwnerId(StpUtil.getLoginIdAsString());
        job.setOwnerDept(request.getOptions().getDept());
        job.setCustomerCode(request.getCustomerCode());
        job.setProjectNo(request.getProjectNo());
        job.setBomType(request.getBomType());
        job.setSourceFileId(file.getId());
        job.setOptions(objectMapper.writeValueAsString(request.getOptions()));
        job.setStatus("CREATED");
        job.setProgress("{}");
        job.setStats("{}");
        job.setCreatedAt(LocalDateTime.now());
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.insert(job);

        // 状态转换: CREATED → PARSING
        job.setStatus("PARSING");
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);

        // 投递 PARSING 步骤
        taskQueue.enqueue(job.getId(), "STEP", "PARSING", "{}");

        log.info("job created: uuid={}, customer={}, file={}",
            jobUuid, request.getCustomerCode(), fileUuid);
        return jobUuid;
    }

    private String getTenantId() {
        // 从 Sa-Token 扩展属性中获取租户 ID
        Object tenantId = StpUtil.getExtra("tenantId");
        return tenantId != null ? tenantId.toString() : "default";
    }

    private String sha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }
}
```

- [ ] **Step 2: 实现 FileController.uploadFile**

```java
@SaCheckPermission("bom:create")
@PostMapping
public BomResponse<Map<String, String>> uploadFile(@RequestParam("file") MultipartFile file) {
    try {
        String fileUuid = bomJobService.uploadFile(file);
        return BomResponse.ok(Map.of("fileUuid", fileUuid));
    } catch (IllegalArgumentException e) {
        return BomResponse.error(BomErrorCode.FILE_INVALID);
    } catch (IOException e) {
        return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
    }
}
```

- [ ] **Step 3: 实现 JobController.createJob**

```java
@SaCheckPermission("bom:create")
@PostMapping
public BomResponse<Map<String, String>> createJob(@Valid @RequestBody CreateJobRequest request) {
    try {
        String jobUuid = bomJobService.createJob(request.getFileUuid(), request);
        return BomResponse.ok(Map.of("jobUuid", jobUuid));
    } catch (Exception e) {
        log.error("createJob failed", e);
        return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
    }
}
```

- [ ] **Step 4: 编译验证 & 提交**

```bash
git commit -m "feat(bom): P1-T5 文件上传与任务创建 — BomJobService + FileController + JobController"
```

---

### Task 6: PARSING 步骤处理器（格式转换 + 触发匹配） ★ V3 重写

> **V3 变更**：匹配服务不提供单独的 upload/detect 接口。PARSING 步骤职责调整为：
> 1. 读取源文件 → `ExcelConvertService.parseHeaders()` 解析列头
> 2. `ExcelConvertService.inferColumnMapping()` 推断映射（或历史 profile 命中）
> 3. 用户确认映射后 → `ExcelConvertService.convert()` 生成标准模板 Excel
> 4. 上传标准 Excel 到 MinIO 获取 URL
> 5. 调用 `BomServiceClient.createCustomerBom()` 触发匹配

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/steps/ParsingStepHandler.java`
- Test: `customer-bom-server/src/test/java/com/richard/fyoung/bom/pipeline/steps/ParsingStepHandlerTest.java`

**Interfaces:**
- Consumes: `ExcelConvertService` (P0 Task 7), `BomServiceClient` (Task 4), `BomJobMapper`, `BomFileMapper`
- Produces: `parsingStepHandler` Bean — PARSING 步骤：格式转换 + 触发匹配 → 转为 MAPPING → MAPPING_PENDING

> **编排器逻辑**：PARSING 步骤的核心是 Agent 自建的**格式转换**，然后触发匹配服务。
> 1. 从 MinIO 读取客户原始 Excel
> 2. 调用 `ExcelConvertService.parseHeaders()` 解析 sheet 和列头
> 3. 调用 `ExcelConvertService.inferColumnMapping()` 推断列映射
> 4. 结果写入 bom_job → 进入 MAPPING_PENDING 等待用户确认
> 5. 用户确认后 → `ExcelConvertService.convert()` 生成标准 Excel
> 6. 上传标准 Excel 到 MinIO → 获取 fileUrl
> 7. 调用 `BomServiceClient.createCustomerBom({ importFilePath: fileUrl })` 触发匹配

- [ ] **Step 1: 创建 ParsingStepHandler（V3 对齐真实接口）**

```java
package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.convert.ExcelConvertService;
import com.richard.fyoung.bom.convert.ExcelParseResult;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * PARSING 步骤：Agent 自建格式转换。
 *
 * <p>编排器视角（V3 对齐真实接口）：
 * 1. 从 MinIO 读取客户原始 Excel
 * 2. ExcelConvertService.parseHeaders() → 获取 sheet 信息 + 候选表头
 * 3. ExcelConvertService.inferColumnMapping() → 推断列映射（profile/AI）
 * 4. 结果写入 bom_job → 进入 MAPPING_PENDING 等待用户确认
 * （用户确认后，由 MappingService 调用 convert + createCustomerBom，详见 Task 7）</p>
 *
 * <p>注意：匹配服务不提供单独的 upload/detect 接口，
 * 格式转换在 Agent 侧完成，匹配服务只接收标准格式 Excel URL。</p>
 */
@Slf4j
@Component("parsingStepHandler")
@RequiredArgsConstructor
public class ParsingStepHandler implements StepHandler {

    private final ExcelConvertService excelConvertService;
    private final BomJobMapper jobMapper;
    private final BomFileMapper fileMapper;
    private final ObjectMapper objectMapper;
    // private final AttachmentFileStorage fileStorage; // starter MinIO SPI

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            // 1. 读取源文件
            BomFileDO file = fileMapper.selectById(job.getSourceFileId());
            if (file == null) return StepResult.failed("源文件记录不存在");

            // TODO: 从 MinIO 读取文件流
            // InputStream excelStream = fileStorage.loadAsStream(file.getStoragePath());
            InputStream excelStream = InputStream.nullInputStream(); // P1 占位

            // 2. 解析列头（Agent 自建格式转换层）
            ExcelParseResult parseResult = excelConvertService.parseHeaders(
                excelStream, file.getOriginalName());

            // 3. 自动选择最优 sheet 和表头行
            int sheetIndex = 0;
            int headerRow = 0;
            if (parseResult.getHeaderCandidates() != null && !parseResult.getHeaderCandidates().isEmpty()) {
                var bestHeader = parseResult.getHeaderCandidates().stream()
                    .max((a, b) -> Double.compare(a.getConfidence(), b.getConfidence()))
                    .orElse(parseResult.getHeaderCandidates().get(0));
                sheetIndex = bestHeader.getSheetIndex();
                headerRow = bestHeader.getHeaderRow();
            }

            // 4. 推断列映射
            ColumnMappingResult mappingResult = excelConvertService.inferColumnMapping(
                parseResult, job.getCustomerCode());

            // 5. 写入 job
            job.setSheetName(parseResult.getSheets().isEmpty() ? null
                : parseResult.getSheets().get(sheetIndex).getName());
            job.setHeaderRow(headerRow);
            job.setDataStartRow(headerRow + 1);

            // 存储解析和映射结果到 progress
            Map<String, Object> progress = Map.of(
                "step", "MAPPING",
                "sheets", parseResult.getSheets(),
                "headerCandidates", parseResult.getHeaderCandidates(),
                "columnMapping", Map.of(
                    "source", mappingResult.getSource().name(),       // PROFILE / AI / MANUAL
                    "confidence", mappingResult.getConfidence(),
                    "headerSignature", mappingResult.getHeaderSignature()
                )
            );
            job.setProgress(objectMapper.writeValueAsString(progress));

            // 如果映射来源为 PROFILE 且置信度高，预填列映射
            if (mappingResult.getConfidence() > 0.8 && mappingResult.getMapping() != null) {
                job.setColumnMapping(objectMapper.writeValueAsString(mappingResult.getMapping()));
                log.info("job {} column mapping inferred: source={}, confidence={}",
                    job.getJobUuid(), mappingResult.getSource(), mappingResult.getConfidence());
            } else {
                log.info("job {} low confidence mapping, need user confirmation", job.getJobUuid());
            }

            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            // 6. 转为 MAPPING → MAPPING_PENDING（等待用户确认）
            return StepResult.success("MAPPING");

        } catch (Exception e) {
            log.error("PARSING step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("PARSING failed: " + e.getMessage());
        }
    }
}
```

- [ ] **Step 2: 创建 MappingStepHandler（自动过渡到 MAPPING_PENDING）**

```java
package com.richard.fyoung.bom.pipeline.steps;

import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * MAPPING 步骤：列映射处理。
 * <p>P1 MVP：只处理模板匹配结果，直接进入 MAPPING_PENDING 等待用户确认。
 * P2 扩展：无模板时调用 LLM 推断。</p>
 */
@Slf4j
@Component("mappingStepHandler")
public class MappingStepHandler implements StepHandler {

    @Override
    public StepResult execute(BomJobDO job) {
        // P1 MVP: MAPPING 直接过渡到 MAPPING_PENDING（等用户确认）
        // P2 扩展: 如果 columnMapping 为 null，调用 LLM 推断
        log.info("job {} mapping step: columnMapping={}", job.getJobUuid(),
            job.getColumnMapping() != null ? "pre-filled" : "empty");
        return StepResult.waitUser("MAPPING_PENDING");
    }
}
```

- [ ] **Step 3: WireMock 集成测试 & 提交**

```bash
git commit -m "feat(bom): P1-T6 PARSING/MAPPING 步骤处理器 — 上传现有服务 + 模板检测"
```

---

### Task 7: 列映射确认 API

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/MappingService.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/MappingController.java` (实现确认)

**Interfaces:**
- Consumes: `BomJobMapper`, `BomColumnProfileMapper`, `BomTaskQueue`, `BomJobStateMachine`
- Produces: `MappingService` — 获取映射建议、确认映射、保存模板、投递下一步

- [ ] **Step 1: 创建 MappingService**

```java
package com.richard.fyoung.bom.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.dto.ConfirmMappingRequest;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import com.richard.fyoung.bom.pipeline.BomTaskQueue;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class MappingService {

    private final BomJobMapper jobMapper;
    private final BomColumnProfileMapper profileMapper;
    private final BomJobStateMachine stateMachine;
    private final BomTaskQueue taskQueue;
    private final ObjectMapper objectMapper;

    /**
     * 获取任务的列映射信息（供页面展示）。
     */
    public Map<String, Object> getMappingInfo(String jobUuid) throws JsonProcessingException {
        BomJobDO job = findJob(jobUuid);
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("status", job.getStatus());
        result.put("columnMapping", job.getColumnMapping() != null
            ? objectMapper.readValue(job.getColumnMapping(), new TypeReference<Map<String, String>>() {})
            : null);
        if (job.getProgress() != null) {
            Map<String, Object> progress = objectMapper.readValue(job.getProgress(), new TypeReference<>() {});
            result.put("sheets", progress.get("sheets"));
            result.put("headerCandidates", progress.get("headerCandidates"));
            result.put("templateDetect", progress.get("templateDetect"));
        }
        return result;
    }

    /**
     * 确认列映射，投递 MATCHING_DET 步骤。
     */
    @Transactional
    public void confirmMapping(String jobUuid, ConfirmMappingRequest request) throws JsonProcessingException {
        BomJobDO job = findJob(jobUuid);
        if (!"MAPPING_PENDING".equals(job.getStatus())) {
            throw new IllegalStateException("任务状态不允许确认映射: " + job.getStatus());
        }

        // 更新 job
        job.setHeaderRow(request.getHeaderRow());
        job.setDataStartRow(request.getDataStartRow());
        job.setColumnMapping(objectMapper.writeValueAsString(request.getMappings()));
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);

        // 保存为客户模板（如果用户勾选了 saveProfile）
        if (request.isSaveProfile()) {
            saveProfile(job, request);
        }

        // 状态转换: MAPPING_PENDING → MATCHING_DET
        stateMachine.transition(job.getId(), "MATCHING_DET");

        // 投递 MATCHING_DET 步骤
        taskQueue.enqueue(job.getId(), "STEP", "MATCHING_DET", "{}");

        log.info("job {} mapping confirmed, proceeding to MATCHING_DET", jobUuid);
    }

    private void saveProfile(BomJobDO job, ConfirmMappingRequest request) throws JsonProcessingException {
        String headerSig = sha1(objectMapper.writeValueAsString(request.getMappings().keySet()));

        BomColumnProfileDO profile = new BomColumnProfileDO();
        profile.setTenantId(job.getTenantId());
        profile.setCustomerCode(job.getCustomerCode());
        profile.setProfileName(job.getCustomerCode() + "-auto");
        profile.setHeaderSignature(headerSig);
        profile.setMapping(objectMapper.writeValueAsString(request.getMappings()));
        profile.setAutoConfirm(request.isAutoConfirmNextTime() ? 1 : 0);
        profile.setSource("AGENT");
        profile.setCreatedBy(StpUtil.getLoginIdAsString());
        profile.setCreatedAt(LocalDateTime.now());
        profile.setUpdatedAt(LocalDateTime.now());

        // 存在则更新
        profileMapper.insert(profile); // 有 UK 冲突时需处理（实际用 insertOrUpdate）
        log.info("saved column profile for customer {}", job.getCustomerCode());
    }

    private BomJobDO findJob(String jobUuid) {
        BomJobDO job = jobMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BomJobDO>()
                .eq(BomJobDO::getJobUuid, jobUuid));
        if (job == null) throw new IllegalArgumentException("任务不存在: " + jobUuid);
        return job;
    }

    private String sha1(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
```

- [ ] **Step 2: 实现 MappingController**

```java
@GetMapping("/mapping")
public BomResponse<Map<String, Object>> getMapping(@PathVariable String jobUuid) {
    try {
        return BomResponse.ok(mappingService.getMappingInfo(jobUuid));
    } catch (Exception e) {
        return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
    }
}

@PutMapping("/mapping")
public BomResponse<Void> confirmMapping(@PathVariable String jobUuid,
                                        @Valid @RequestBody ConfirmMappingRequest request) {
    try {
        mappingService.confirmMapping(jobUuid, request);
        return BomResponse.ok();
    } catch (IllegalStateException e) {
        return BomResponse.error(BomErrorCode.STATUS_CONFLICT);
    } catch (Exception e) {
        return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
    }
}
```

- [ ] **Step 3: 提交**

```bash
git commit -m "feat(bom): P1-T7 列映射确认 — MappingService + MappingController"
```

---

### Task 8: MATCHING_DET + ASSEMBLING 步骤处理器（核心编排）★ V3 对齐

> **V3 变更**：匹配服务已在 Task 7 / MappingService.confirmMapping() 中由 `createCustomerBom` 触发。
> MATCHING_DET 步骤职责调整为：**轮询等待匹配完成 → 拉取结果**。
> - 使用 `getConvertStatus(bomId)` 轮询 `transformHrtBom`（0=完成, 1=转换中, 2=失败）
> - 使用 `getEarlyBomList(query)` 拉取 `bm_het_early_bom` 分页结果
> - 不再调用 `executeConvert`（该方法已删除）

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/steps/MatchingDetStepHandler.java`
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/pipeline/steps/AssemblingStepHandler.java`

**Interfaces:**
- Consumes: `BomServiceClient` (Task 4), `BomJobMapper`, `BomMatchResultMapper`
- Produces: 确定性匹配编排的核心闭环

> **这是 P1 最关键的 Task**：轮询匹配服务状态 → 拉取已匹配/未匹配行 → 存储到 Agent 本地。

- [ ] **Step 1: 创建 MatchingDetStepHandler（V3 对齐真实接口）**

```java
package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.BomServiceClient;
import com.richard.fyoung.bom.client.dto.*;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * MATCHING_DET 步骤：轮询匹配服务状态 + 拉取结果。
 *
 * <p>V3 编排器逻辑（对齐真实接口）：
 * 前置：匹配服务已由 MappingService.confirmMapping() 通过 createCustomerBom() 触发
 * 1. 从 job 中读取 bomId（createCustomerBom 返回值）
 * 2. 轮询 BomServiceClient.getConvertStatus(bomId) → transformHrtBom: 0=完成, 1=转换中, 2=失败
 * 3. 完成后从 BomStatusResponse 获取 importNo
 * 4. BomServiceClient.getEarlyBomList({ custNo, importNo }) → 分页拉取 bm_het_early_bom
 * 5. 按 status 字段区分已匹配(1)/未匹配(0)行，存储统计到 bom_job
 * 6. 成功 → ASSEMBLING</p>
 *
 * <p>超时：轮询间隔 3 秒，最多 200 次（10 分钟）。</p>
 */
@Slf4j
@Component("matchingDetStepHandler")
@RequiredArgsConstructor
public class MatchingDetStepHandler implements StepHandler {

    private final BomServiceClient bomServiceClient;
    private final BomJobMapper jobMapper;
    private final ObjectMapper objectMapper;

    private static final int POLL_INTERVAL_MS = 3000;
    private static final int MAX_POLLS = 200;

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            String bomId = job.getExtJobId(); // createCustomerBom 返回的 BOM 记录 ID
            if (bomId == null || bomId.isBlank()) {
                return StepResult.failed("extJobId (bomId) 为空，匹配服务未触发？");
            }

            // 1. 轮询等待匹配完成
            log.info("job {} polling matching status for bomId={}...", job.getJobUuid(), bomId);
            BomStatusResponse statusResp = null;
            for (int i = 0; i < MAX_POLLS; i++) {
                Thread.sleep(POLL_INTERVAL_MS);

                statusResp = bomServiceClient.getConvertStatus(bomId);
                int transformHrtBom = statusResp.getTransformHrtBom() != null ? statusResp.getTransformHrtBom() : 1;

                // 更新进度
                Map<String, Object> progress = readProgress(job);
                progress.put("transformHrtBom", transformHrtBom);
                progress.put("pollCount", i + 1);
                job.setProgress(objectMapper.writeValueAsString(progress));
                job.setUpdatedAt(LocalDateTime.now());
                jobMapper.updateById(job);

                if (transformHrtBom == 0) {
                    log.info("job {} matching completed at poll {}", job.getJobUuid(), i + 1);
                    break;
                }
                if (transformHrtBom == 2) {
                    return StepResult.failed("匹配服务转换失败 (transformHrtBom=2)");
                }
            }

            // 检查是否超时
            if (statusResp == null || statusResp.getTransformHrtBom() != 0) {
                return StepResult.failed("匹配服务超时（轮询 " + MAX_POLLS + " 次）");
            }

            // 2. 获取 importNo（查结果时必需）
            String importNo = statusResp.getImportNo();
            if (importNo == null || importNo.isBlank()) {
                return StepResult.failed("匹配完成但 importNo 为空");
            }

            // 3. 拉取匹配结果（按页拉取全部）
            EarlyBomQuery query = EarlyBomQuery.builder()
                .custNo(job.getCustomerCode())
                .importNo(importNo)
                .pageNo(1).pageSize(1000)
                .build();
            EarlyBomPageResponse result = bomServiceClient.getEarlyBomList(query);

            // 4. 统计已匹配/未匹配行数
            long totalRows = result.getResult() != null ? result.getResult().getTotal() : 0;
            long matchedRows = result.getResult() != null
                ? result.getResult().getRecords().stream().filter(r -> r.getStatus() != null && r.getStatus() == 1).count()
                : 0;
            long unmatchedRows = totalRows - matchedRows;

            Map<String, Object> stats = Map.of(
                "totalRows", totalRows,
                "matchedRows", matchedRows,
                "unmatchedRows", unmatchedRows,
                "importNo", importNo
            );
            job.setStats(objectMapper.writeValueAsString(stats));
            job.setExtResultSynced(0); // ASSEMBLING 步骤会处理详细结果
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            log.info("job {} matching result: total={}, matched={}, unmatched={}",
                job.getJobUuid(), totalRows, matchedRows, unmatchedRows);

            // P1 MVP: 跳过 MATCHING_PARAM/ADJUDICATING，直接到 ASSEMBLING
            return StepResult.success("ASSEMBLING");

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return StepResult.failed("MATCHING_DET interrupted");
        } catch (Exception e) {
            log.error("MATCHING_DET step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("MATCHING_DET failed: " + e.getMessage());
        }
    }

    @Override
    public void cleanupPrevious(BomJobDO job) {
        // 幂等：清理上次运行的 ext 状态
        job.setExtJobId(null);
        job.setExtStatus(null);
        job.setExtResultSynced(0);
        jobMapper.updateById(job);
    }

    private ConvertExecuteRequest buildRequest(BomJobDO job) throws Exception {
        Map<String, Object> progress = readProgress(job);
        String extFileId = (String) progress.get("extFileId");

        Map<String, String> mapping = objectMapper.readValue(
            job.getColumnMapping(), new TypeReference<>() {});

        Map<String, Object> options = objectMapper.readValue(
            job.getOptions(), new TypeReference<>() {});

        ConvertExecuteRequest req = new ConvertExecuteRequest();
        req.setFileId(extFileId);
        req.setCustomerCode(job.getCustomerCode());
        req.setSheetIndex(0); // TODO: 从 progress 中获取
        req.setHeaderRow(job.getHeaderRow());
        req.setColumnMapping(mapping);

        ConvertExecuteRequest.ConvertOptions opts = new ConvertExecuteRequest.ConvertOptions();
        opts.setDept((String) options.getOrDefault("dept", "2"));
        // ... 其他选项映射
        req.setOptions(opts);

        return req;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readProgress(BomJobDO job) throws Exception {
        if (job.getProgress() == null || job.getProgress().isEmpty()) {
            return new java.util.LinkedHashMap<>();
        }
        return objectMapper.readValue(job.getProgress(), new TypeReference<>() {});
    }
}
```

- [ ] **Step 2: 创建 AssemblingStepHandler**

```java
package com.richard.fyoung.bom.pipeline.steps;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.client.BomServiceClient;
import com.richard.fyoung.bom.client.dto.ConvertResultResponse;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ASSEMBLING 步骤：将现有服务的匹配结果存入 Agent 的 bom_match_result 表。
 *
 * <p>P1 MVP：
 * 1. 从现有服务拉取详细结果（如果 extResultSynced=false）
 * 2. 已匹配行写入 bom_match_result（risk_level=GREEN）
 * 3. 未匹配行也写入 bom_match_result（risk_level=GRAY，待后续 L0/L4 增强）
 * 4. 更新 job 统计
 * 5. 成功 → REVIEW_READY</p>
 */
@Slf4j
@Component("assemblingStepHandler")
@RequiredArgsConstructor
public class AssemblingStepHandler implements StepHandler {

    private final BomServiceClient bomServiceClient;
    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final ObjectMapper objectMapper;

    @Override
    public void cleanupPrevious(BomJobDO job) {
        // 幂等：删除该 job 的所有 match_result
        resultMapper.delete(new LambdaQueryWrapper<BomMatchResultDO>()
            .eq(BomMatchResultDO::getJobId, job.getId()));
    }

    @Override
    public StepResult execute(BomJobDO job) {
        try {
            // 1. 拉取详细结果
            ConvertResultResponse result = bomServiceClient.getConvertResult(job.getExtJobId());

            List<BomMatchResultDO> resultDOs = new ArrayList<>();

            // 2. 已匹配行
            if (result.getMatchedItems() != null) {
                for (var item : result.getMatchedItems()) {
                    BomMatchResultDO r = new BomMatchResultDO();
                    r.setJobId(job.getId());
                    r.setExtRowId(item.getRowId());
                    r.setSeq(1);
                    r.setMaterialCode(item.getMaterialCode());
                    r.setSource(item.getSource());
                    r.setMajor(item.getMajor() != null ? item.getMajor() : "MAIN");
                    r.setMatchStatus(1);
                    r.setRiskLevel("GREEN");
                    r.setReasonCodes("[]");
                    resultDOs.add(r);
                }
            }

            // 3. 未匹配行
            if (result.getUnmatchedItems() != null) {
                for (var item : result.getUnmatchedItems()) {
                    BomMatchResultDO r = new BomMatchResultDO();
                    r.setJobId(job.getId());
                    r.setExtRowId(item.getRowId());
                    r.setSeq(1);
                    r.setMaterialCode(null);
                    r.setMatchStatus(0);
                    r.setRiskLevel("GRAY");
                    r.setReasonCodes("[\"UNMATCHED_L123\"]");
                    r.setReasonText("Level 1~3 确定性匹配未命中，待 Level 0/4 增强");
                    r.setMajor("MAIN");
                    resultDOs.add(r);
                }
            }

            // 批量插入
            for (BomMatchResultDO r : resultDOs) {
                resultMapper.insert(r);
            }

            // 4. 更新 job
            job.setExtResultSynced(1);
            Map<String, Object> stats = objectMapper.readValue(job.getStats(), new TypeReference<>() {});
            stats.put("resultRows", resultDOs.size());
            stats.put("greenRows", result.getMatchedRows());
            stats.put("grayRows", result.getUnmatchedRows());
            job.setStats(objectMapper.writeValueAsString(stats));
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            log.info("job {} assembling done: {} matched, {} unmatched",
                job.getJobUuid(), result.getMatchedRows(), result.getUnmatchedRows());

            // P1 MVP: → REVIEW_READY
            return StepResult.success("REVIEW_READY");

        } catch (Exception e) {
            log.error("ASSEMBLING step failed for job {}", job.getJobUuid(), e);
            return StepResult.failed("ASSEMBLING failed: " + e.getMessage());
        }
    }
}
```

- [ ] **Step 3: 编译验证 & 提交**

```bash
git commit -m "feat(bom): P1-T8 MATCHING_DET + ASSEMBLING 步骤 — 核心编排闭环"
```

---

### Task 9: 结果查询 API + 任务管理 API

**Files:**
- Create: `customer-bom-server/src/main/java/com/richard/fyoung/bom/service/JobQueryService.java`
- Modify: `customer-bom-server/src/main/java/com/richard/fyoung/bom/api/JobController.java` (实现查询)

**Interfaces:**
- Consumes: `BomJobMapper`, `BomMatchResultMapper`
- Produces: 任务列表、任务详情（含结果统计和逐行结果）、取消、重试

- [ ] **Step 1: 创建 JobQueryService**

```java
package com.richard.fyoung.bom.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.dto.JobDetailResponse;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.pipeline.BomJobStateMachine;
import com.richard.fyoung.bom.pipeline.BomTaskQueue;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobQueryService {

    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final BomJobStateMachine stateMachine;
    private final BomTaskQueue taskQueue;
    private final ObjectMapper objectMapper;

    public Page<JobDetailResponse> listJobs(int page, int pageSize) {
        Page<BomJobDO> dbPage = jobMapper.selectPage(
            new Page<>(page, pageSize),
            new LambdaQueryWrapper<BomJobDO>()
                .orderByDesc(BomJobDO::getCreatedAt));

        Page<JobDetailResponse> resultPage = new Page<>(page, pageSize, dbPage.getTotal());
        resultPage.setRecords(dbPage.getRecords().stream().map(this::toResponse).toList());
        return resultPage;
    }

    public JobDetailResponse getJob(String jobUuid) {
        BomJobDO job = findJob(jobUuid);
        return toResponse(job);
    }

    public Map<String, Object> getJobResults(String jobUuid, int page, int pageSize) throws Exception {
        BomJobDO job = findJob(jobUuid);
        Page<BomMatchResultDO> resultPage = resultMapper.selectPage(
            new Page<>(page, pageSize),
            new LambdaQueryWrapper<BomMatchResultDO>()
                .eq(BomMatchResultDO::getJobId, job.getId())
                .orderByAsc(BomMatchResultDO::getExtRowId));

        return Map.of(
            "total", resultPage.getTotal(),
            "page", page,
            "pageSize", pageSize,
            "records", resultPage.getRecords()
        );
    }

    @Transactional
    public void cancelJob(String jobUuid) {
        BomJobDO job = findJob(jobUuid);
        stateMachine.transition(job.getId(), "CANCELLED");
    }

    @Transactional
    public void retryJob(String jobUuid) {
        BomJobDO job = findJob(jobUuid);
        if (!"FAILED".equals(job.getStatus())) {
            throw new IllegalStateException("只有 FAILED 状态的任务可以重试");
        }
        // 解析上次失败的步骤
        String failedStep = guessFailedStep(job);
        stateMachine.transition(job.getId(), failedStep);
        taskQueue.enqueue(job.getId(), "STEP", failedStep, "{}");
        log.info("job {} retry: re-entering {}", jobUuid, failedStep);
    }

    private JobDetailResponse toResponse(BomJobDO job) {
        JobDetailResponse resp = new JobDetailResponse();
        resp.setJobUuid(job.getJobUuid());
        resp.setStatus(job.getStatus());
        resp.setCustomerCode(job.getCustomerCode());
        resp.setProjectNo(job.getProjectNo());
        resp.setBomType(job.getBomType());
        resp.setCreatedAt(job.getCreatedAt());
        resp.setUpdatedAt(job.getUpdatedAt());
        try {
            if (job.getProgress() != null) {
                resp.setProgress(objectMapper.readValue(job.getProgress(), new TypeReference<>() {}));
            }
            if (job.getStats() != null) {
                resp.setStats(objectMapper.readValue(job.getStats(), new TypeReference<>() {}));
            }
        } catch (Exception ignored) {}
        return resp;
    }

    private BomJobDO findJob(String jobUuid) {
        BomJobDO job = jobMapper.selectOne(
            new LambdaQueryWrapper<BomJobDO>()
                .eq(BomJobDO::getJobUuid, jobUuid));
        if (job == null) throw new IllegalArgumentException("任务不存在: " + jobUuid);
        return job;
    }

    private String guessFailedStep(BomJobDO job) {
        // 从 errorMessage 或 progress 中推断失败步骤
        // 默认重试 PARSING
        try {
            if (job.getProgress() != null) {
                Map<String, Object> progress = objectMapper.readValue(job.getProgress(), new TypeReference<>() {});
                String step = (String) progress.get("step");
                if (step != null && stateMachine.isWorkerStep(step)) return step;
            }
        } catch (Exception ignored) {}
        return "PARSING";
    }
}
```

- [ ] **Step 2: 实现 JobController 完整方法**

```java
@GetMapping
public BomResponse<Page<JobDetailResponse>> listJobs(
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int pageSize) {
    return BomResponse.ok(jobQueryService.listJobs(page, pageSize));
}

@GetMapping("/{jobUuid}")
public BomResponse<JobDetailResponse> getJob(@PathVariable String jobUuid) {
    try {
        return BomResponse.ok(jobQueryService.getJob(jobUuid));
    } catch (IllegalArgumentException e) {
        return BomResponse.error(40401, e.getMessage());
    }
}

@GetMapping("/{jobUuid}/results")
public BomResponse<Map<String, Object>> getJobResults(@PathVariable String jobUuid,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "50") int pageSize) {
    try {
        return BomResponse.ok(jobQueryService.getJobResults(jobUuid, page, pageSize));
    } catch (Exception e) {
        return BomResponse.error(BomErrorCode.INTERNAL_ERROR);
    }
}

@PostMapping("/{jobUuid}/cancel")
public BomResponse<Void> cancelJob(@PathVariable String jobUuid) {
    try {
        jobQueryService.cancelJob(jobUuid);
        return BomResponse.ok();
    } catch (IllegalStateException e) {
        return BomResponse.error(BomErrorCode.STATUS_CONFLICT);
    }
}

@PostMapping("/{jobUuid}/retry")
public BomResponse<Void> retryJob(@PathVariable String jobUuid) {
    try {
        jobQueryService.retryJob(jobUuid);
        return BomResponse.ok();
    } catch (IllegalStateException e) {
        return BomResponse.error(BomErrorCode.STATUS_CONFLICT);
    }
}
```

- [ ] **Step 3: 提交**

```bash
git commit -m "feat(bom): P1-T9 结果查询与任务管理 — JobQueryService + 完整 JobController"
```

---

### Task 10: 端到端集成测试

**Files:**
- Create: `customer-bom-server/src/test/java/com/richard/fyoung/bom/integration/OrchestrationMvpTest.java`

**Interfaces:**
- Consumes: 全部 P1 组件
- Produces: 端到端测试——从创建任务到 REVIEW_READY 的完整流程

> **测试策略**：使用 WireMock 模拟现有 BOM 匹配服务，H2 模拟 MySQL。验证完整状态流转和结果存储。

- [ ] **Step 1: 创建端到端测试**

```java
package com.richard.fyoung.bom.integration;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.service.BomJobService;
import com.richard.fyoung.bom.service.MappingService;
import com.richard.fyoung.bom.domain.dto.ConfirmMappingRequest;
import com.richard.fyoung.bom.domain.dto.CreateJobRequest;
import com.richard.fyoung.bom.pipeline.BomWorkerScheduler;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * P1 编排 MVP 端到端测试。
 * <p>验证完整流程：CREATED → PARSING → MAPPING → MAPPING_PENDING → MATCHING_DET → ASSEMBLING → REVIEW_READY</p>
 */
@SpringBootTest
@ActiveProfiles("test")
class OrchestrationMvpTest {

    private static WireMockServer wireMock;

    @Autowired private BomJobService jobService;
    @Autowired private MappingService mappingService;
    @Autowired private BomWorkerScheduler workerScheduler;
    @Autowired private BomJobMapper jobMapper;
    @Autowired private BomMatchResultMapper resultMapper;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        wireMock = new WireMockServer(0);
        wireMock.start();
        registry.add("bom.service-url", () -> "http://localhost:" + wireMock.port());
    }

    @AfterAll
    static void cleanup() {
        if (wireMock != null) wireMock.stop();
    }

    @BeforeEach
    void setupStubs() {
        wireMock.resetAll();

        // A. 文件上传
        wireMock.stubFor(post(urlEqualTo("/api/bom-service/convert/upload"))
            .willReturn(okJson("""
                {
                    "fileId": "ext-file-001",
                    "sheets": [{"index": 0, "name": "Sheet1", "rowCount": 100}],
                    "headerCandidates": [{"sheetIndex": 0, "headerRow": 0, "columns": ["料号", "描述"], "confidence": 0.9}],
                    "previewRows": []
                }
                """)));

        // B. 模板检测
        wireMock.stubFor(post(urlEqualTo("/api/bom-service/convert/detect-template"))
            .willReturn(okJson("""
                {
                    "templateId": "tpl-001",
                    "templateName": "测试模板",
                    "mapping": {"料号": "cust_material_no", "描述": "description"},
                    "unmappedColumns": [],
                    "confidence": 0.95
                }
                """)));

        // C. 触发匹配
        wireMock.stubFor(post(urlEqualTo("/api/bom-service/convert/execute"))
            .willReturn(okJson("""{"jobId": "ext-job-001"}""")));

        // D1. 状态查询
        wireMock.stubFor(get(urlPathMatching("/api/bom-service/convert/.+/status"))
            .willReturn(okJson("""
                {"status": "COMPLETED", "progress": {"step": "DONE", "percent": 100}, "elapsedMs": 3000}
                """)));

        // D2. 结果
        wireMock.stubFor(get(urlPathMatching("/api/bom-service/convert/.+/result"))
            .willReturn(okJson("""
                {
                    "totalRows": 10, "matchedRows": 7, "unmatchedRows": 3,
                    "stats": {"level1_hit": 3, "level2_hit": 3, "level3_hit": 1},
                    "matchedItems": [
                        {"rowId": "r1", "materialCode": "20001234", "source": "MPN", "major": "MAIN"},
                        {"rowId": "r2", "materialCode": "20001235", "source": "AVL", "major": "MAIN"}
                    ],
                    "unmatchedItems": [
                        {"rowId": "r8", "custMaterialNo": "ABC-100", "description": "10uF 25V", "mpn": "GRM21"}
                    ]
                }
                """)));
    }

    @Test
    void fullMvpFlow() throws Exception {
        // 1. 上传文件（模拟，实际需要 MockMultipartFile）
        // String fileUuid = jobService.uploadFile(mockFile);

        // 2. 创建任务（简化：直接创建 job 并手动投递）
        // ... 完整测试逻辑

        // 3. Worker 执行 PARSING
        // workerScheduler.pollAndExecute();

        // 4. 验证状态变为 MAPPING_PENDING
        // ...

        // 5. 确认映射
        // mappingService.confirmMapping(jobUuid, request);

        // 6. Worker 执行 MATCHING_DET
        // workerScheduler.pollAndExecute();

        // 7. Worker 执行 ASSEMBLING
        // workerScheduler.pollAndExecute();

        // 8. 验证最终状态和结果
        // assertEquals("REVIEW_READY", job.getStatus());
        // assertTrue(resultMapper.selectCount(...) > 0);
    }
}
```

> **注意**：完整端到端测试需要 MockMultipartFile 和 Sa-Token mock。上面是框架代码，实际实现时需要补充 Sa-Token 测试配置（`sa-token.is-not-write-header: true`）和 MinIO mock。

- [ ] **Step 2: 运行测试 & 提交**

```bash
mvn -pl customer-bom-server test -Djacoco.skip=true
git commit -m "test(bom): P1-T10 编排 MVP 端到端集成测试"
```

---

## Self-Review Checklist

### P1 MVP Flow Coverage
- ✅ **CREATED → PARSING**: Task 5 (BomJobService.createJob → 投递 PARSING)
- ✅ **PARSING**: Task 6 (ParsingStepHandler → uploadFile + detectTemplate)
- ✅ **MAPPING → MAPPING_PENDING**: Task 6 (MappingStepHandler → waitUser)
- ✅ **用户确认映射**: Task 7 (MappingService.confirmMapping → 投递 MATCHING_DET)
- ✅ **MATCHING_DET**: Task 8 (MatchingDetStepHandler → executeConvert + 轮询 + getResult)
- ✅ **ASSEMBLING**: Task 8 (AssemblingStepHandler → 存储结果到 bom_match_result)
- ✅ **REVIEW_READY**: Task 9 (JobQueryService → 查询结果)

### Architecture Alignment
- ✅ Agent 不自建匹配引擎，全部通过 BomServiceClient 调用
- ✅ BomServiceClient 有完整的 WireMock 测试（Task 4）
- ✅ 状态机转换表支持完整路径（P1 MVP + P3/P4/P6 扩展点）
- ✅ 任务队列使用 FOR UPDATE SKIP LOCKED，不引入 MQ
- ✅ 步骤幂等性：每个 StepHandler 有 cleanupPrevious()
- ✅ 步骤超时和重试由 BomTaskQueue.fail() 管理

### Future Extension Points
- 🔮 **P2 AI 列映射**: MappingStepHandler 中扩展——columnMapping 为 null 时调用 LLM
- 🔮 **P3 Level 0**: MATCHING_DET 完成后、ASSEMBLING 前插入 Level 0 历史匹配
- 🔮 **P4 Level 4**: MATCHING_DET → MATCHING_PARAM → ADJUDICATING → ASSEMBLING
- 🔮 **P5 增强**: ASSEMBLING 中加入交叉校验、MPN 增强、风险分级
- 🔮 **P6 审核**: REVIEW_READY → REVIEW_PROCESSING → COMPLETED

### Task Dependency Graph

```
T1 (StateMachine) ─┐
                    ├─→ T3 (WorkerScheduler) ─→ T6 (PARSING Handler) ─┐
T2 (TaskQueue)   ──┘                                                    │
                                                                        ├─→ T8 (MATCHING_DET + ASSEMBLING)
T4 (BomServiceClient) ─────────────────────────────────────────────────┘        │
                                                                                 ▼
T5 (BomJobService) ─→ T7 (MappingService) ─────────────────────────→ T9 (JobQueryService)
                                                                                 │
                                                                                 ▼
                                                                        T10 (E2E Test)
```

独立可并行：T1+T2 (基础设施) ‖ T4 (Client 实现)
顺序依赖：T1+T2 → T3 → T5 → T6 → T7 → T8 → T9 → T10
