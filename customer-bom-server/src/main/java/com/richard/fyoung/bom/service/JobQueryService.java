package com.richard.fyoung.bom.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.domain.dto.JobDetailResponse;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.bom.agent.BomAgentJobExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class JobQueryService {

    private final BomJobMapper jobMapper;
    private final BomMatchResultMapper resultMapper;
    private final BomAgentJobExecutor agentJobExecutor;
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

    public Map<String, Object> getJobResults(String jobUuid, int page, int pageSize) {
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
        if ("COMPLETED".equals(job.getStatus()) || "CANCELLED".equals(job.getStatus())) {
            throw new IllegalStateException("任务已终态，不可取消: " + job.getStatus());
        }
        job.setStatus("CANCELLED");
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);
        log.info("job {} cancelled", jobUuid);
    }

    /**
     * Agent 执行中的中间态。任务停在这些状态且当前没有 Agent 在跑（进程重启、旧版本遗留的卡死任务等），
     * 说明它已无人推进，允许与 FAILED 一样重试。
     */
    private static final Set<String> TRANSIENT_STATUSES = Set.of(
        "CREATED", "PARSING", "MAPPING", "MATCHING_DET",
        "MATCHING_PARAM", "ADJUDICATING", "ASSEMBLING");

    /**
     * 重试任务：Agent 模式下直接重新启动 Agent 执行。
     *
     * <p>允许重试的任务：FAILED，或停在中间态但没有 Agent 在执行的"卡死"任务。
     * 不加 {@code @Transactional}：只有一条原子 UPDATE，且须保证 Agent 线程读到已提交的状态。</p>
     */
    public void retryJob(String jobUuid) {
        BomJobDO job = findJob(jobUuid);
        boolean failed = "FAILED".equals(job.getStatus());
        boolean stuck = TRANSIENT_STATUSES.contains(job.getStatus())
            && !agentJobExecutor.isRunning(job.getId());
        if (!failed && !stuck) {
            throw new IllegalStateException(TRANSIENT_STATUSES.contains(job.getStatus())
                ? "任务正在执行中，请稍后再试"
                : "只有失败或卡死的任务可以重试，当前状态: " + job.getStatus());
        }
        // 重置状态，Agent 根据当前状态自行判断从哪步开始。
        // 用条件更新：updateById 会忽略 null，无法清空 errorMessage
        jobMapper.update(null, new LambdaUpdateWrapper<BomJobDO>()
            .eq(BomJobDO::getId, job.getId())
            .set(BomJobDO::getStatus, "CREATED")
            .set(BomJobDO::getErrorMessage, null)
            .set(BomJobDO::getUpdatedAt, LocalDateTime.now()));
        agentJobExecutor.executeAsync(job.getId(), job.getTenantId());
        log.info("job {} retry: agent re-started", jobUuid);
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

}
