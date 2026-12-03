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
import com.richard.fyoung.bom.agent.BomAgentJobExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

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
     * 重试失败任务：Agent 模式下直接重新启动 Agent 执行。
     */
    @Transactional
    public void retryJob(String jobUuid) {
        BomJobDO job = findJob(jobUuid);
        if (!"FAILED".equals(job.getStatus())) {
            throw new IllegalStateException("只有 FAILED 状态的任务可以重试");
        }
        // 重置状态，Agent 根据当前状态自行判断从哪步开始
        job.setStatus("CREATED");
        job.setErrorMessage(null);
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);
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
