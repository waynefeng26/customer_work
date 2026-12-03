package com.richard.fyoung.bom.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomAgentJobExecutor;
import com.richard.fyoung.bom.domain.dto.ConfirmMappingRequest;
import com.richard.fyoung.bom.domain.entity.BomColumnProfileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomColumnProfileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class MappingService {

    private final BomJobMapper jobMapper;
    private final BomColumnProfileMapper profileMapper;
    private final BomAgentJobExecutor agentJobExecutor;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    /**
     * 获取任务的列映射信息（供页面展示）。
     */
    public Map<String, Object> getMappingInfo(String jobUuid) throws JsonProcessingException {
        BomJobDO job = findJob(jobUuid);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", job.getStatus());
        result.put("columnMapping", job.getColumnMapping() != null
            ? objectMapper.readValue(job.getColumnMapping(), new TypeReference<Map<String, String>>() {})
            : null);
        if (job.getProgress() != null) {
            Map<String, Object> progress = objectMapper.readValue(job.getProgress(), new TypeReference<>() {});
            result.put("sheets", progress.get("sheets"));
            result.put("headerCandidates", progress.get("headerCandidates"));
            result.put("columnMappingInfo", progress.get("columnMapping"));
        }
        return result;
    }

    /**
     * 确认列映射，恢复 Agent 继续执行。
     *
     * <p>重构后流程（Agent 驱动）：</p>
     * <ol>
     *   <li>更新 job 的列映射到数据库</li>
     *   <li>可选保存为客户模板</li>
     *   <li>恢复 Agent 执行 — Agent 按 SOP 从步骤 2（确定性匹配）开始，
     *       内部由 {@code BomMatchPipelineTool} 完成格式转换 + 匹配服务调用 + 结果拉取</li>
     * </ol>
     *
     * <p>重构前的格式转换 / MinIO 上传 / 匹配服务调用 / extJobId 写入 / 状态机推进 / 任务入队
     * 全部下沉到 {@code BomMatchPipelineTool} 内，本方法只做数据持久化和 Agent 恢复。</p>
     */
    @Transactional
    public void confirmMapping(String jobUuid, ConfirmMappingRequest request) throws Exception {
        BomJobDO job = findJob(jobUuid);
        if (!"MAPPING_PENDING".equals(job.getStatus())) {
            throw new IllegalStateException("任务状态不允许确认映射: " + job.getStatus());
        }

        // 1. 更新 job 的列映射
        job.setHeaderRow(request.getHeaderRow());
        job.setDataStartRow(request.getDataStartRow());
        job.setColumnMapping(objectMapper.writeValueAsString(request.getMappings()));
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);

        // 2. 保存为客户模板
        if (request.isSaveProfile()) {
            saveProfile(job, request);
        }

        // 3. 恢复 Agent 执行（异步，不阻塞 API 请求）
        String tenantId = resolveTenantId();
        agentJobExecutor.resumeAfterMappingConfirm(job.getId(), tenantId);

        log.info("job {} mapping confirmed, agent resumed from MAPPING_PENDING", jobUuid);
    }

    private void saveProfile(BomJobDO job, ConfirmMappingRequest request) throws JsonProcessingException {
        String headerSig = sha1(objectMapper.writeValueAsString(request.getMappings().keySet()));

        BomColumnProfileDO profile = new BomColumnProfileDO();
        profile.setTenantId(job.getTenantId());
        profile.setCustomerCode(job.getCustomerCode());
        profile.setProfileName(job.getCustomerCode() + "-auto");
        profile.setHeaderSignature(headerSig);
        profile.setMapping(objectMapper.writeValueAsString(request.getMappings()));
        profile.setAutoConfirm(request.isAutoConfirmNextTime());
        profile.setSource("AGENT");
        profile.setCreatedBy(StpUtil.getLoginIdAsString());
        profile.setCreatedAt(LocalDateTime.now());
        profile.setUpdatedAt(LocalDateTime.now());

        profileMapper.insert(profile);
        log.info("saved column profile for customer {}", job.getCustomerCode());
    }

    private String resolveTenantId() {
        try {
            Object tenantId = StpUtil.getExtra("tenantId");
            return tenantId != null ? tenantId.toString() : "default";
        } catch (Exception e) {
            return "default";
        }
    }

    private BomJobDO findJob(String jobUuid) {
        BomJobDO job = jobMapper.selectOne(
            new LambdaQueryWrapper<BomJobDO>()
                .eq(BomJobDO::getJobUuid, jobUuid));
        if (job == null) throw new IllegalArgumentException("任务不存在: " + jobUuid);
        return job;
    }

    private String sha1(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
