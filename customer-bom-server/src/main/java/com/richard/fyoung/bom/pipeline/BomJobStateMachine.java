package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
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

    /**
     * 合法的状态转换表。
     * key = 当前状态, value = 允许转换到的状态集合。
     */
    public static final Map<String, Set<String>> TRANSITIONS = Map.ofEntries(
        Map.entry("CREATED",           Set.of("PARSING", "CANCELLED")),
        Map.entry("PARSING",           Set.of("MAPPING", "FAILED")),
        Map.entry("MAPPING",           Set.of("MAPPING_PENDING", "FAILED")),
        Map.entry("MAPPING_PENDING",   Set.of("MATCHING_DET", "CANCELLED")),
        Map.entry("MATCHING_DET",      Set.of("MATCHING_PARAM", "ASSEMBLING", "FAILED")),
        Map.entry("MATCHING_PARAM",    Set.of("ADJUDICATING", "ASSEMBLING", "FAILED")),
        Map.entry("ADJUDICATING",      Set.of("ASSEMBLING", "FAILED")),
        Map.entry("ASSEMBLING",        Set.of("HISTORY_DET", "FAILED")),
        Map.entry("HISTORY_DET",       Set.of("CROSS_CHECK", "FAILED")),
        Map.entry("CROSS_CHECK",       Set.of("RISK_GRADING", "FAILED")),
        Map.entry("RISK_GRADING",      Set.of("REVIEW_READY", "FAILED")),
        Map.entry("REVIEW_READY",      Set.of("REVIEW_PROCESSING", "CANCELLED")),
        Map.entry("REVIEW_PROCESSING", Set.of("COMPLETED", "FAILED")),
        Map.entry("COMPLETED",         Set.of("REVIEW_PROCESSING")),
        Map.entry("FAILED",            Set.of("PARSING", "MAPPING", "MATCHING_DET",
                                               "MATCHING_PARAM", "ADJUDICATING",
                                               "ASSEMBLING", "CROSS_CHECK",
                                               "RISK_GRADING", "REVIEW_PROCESSING"))
    );

    /**
     * Worker 自动推进的步骤 → 对应的 StepHandler Bean 名称。
     */
    private static final Map<String, String> WORKER_STEP_HANDLERS = Map.ofEntries(
        Map.entry("PARSING",           "parsingStepHandler"),
        Map.entry("MAPPING",           "mappingStepHandler"),
        Map.entry("MATCHING_DET",      "matchingDetStepHandler"),
        Map.entry("MATCHING_PARAM",    "matchingParamStepHandler"),
        Map.entry("ASSEMBLING",        "assemblingStepHandler"),
        Map.entry("HISTORY_DET",       "historyDetStepHandler"),
        Map.entry("CROSS_CHECK",       "crossCheckStepHandler"),
        Map.entry("RISK_GRADING",      "riskGradingStepHandler"),
        Map.entry("REVIEW_PROCESSING", "reviewProcessingStepHandler")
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
        String fromStatus = job.getStatus();
        if (!canTransition(fromStatus, toStatus)) {
            throw new IllegalStateException(
                String.format("illegal transition: %s → %s (jobId=%d)", fromStatus, toStatus, jobId));
        }
        job.setStatus(toStatus);
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);
        log.info("job {} transitioned: {} → {}", job.getJobUuid(), fromStatus, toStatus);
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
