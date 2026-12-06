package com.richard.fyoung.bom.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.convert.ExcelParseResult;
import com.richard.fyoung.bom.convert.StandardTemplateFields;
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

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class MappingService {

    private final BomJobMapper jobMapper;
    private final BomColumnProfileMapper profileMapper;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    /**
     * 获取任务的列映射信息（供页面展示）。
     */
    public Map<String, Object> getMappingInfo(String jobUuid) throws JsonProcessingException {
        BomJobDO job = findJob(jobUuid);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", job.getStatus());
        result.put("sheetName", job.getSheetName());
        result.put("headerRow", job.getHeaderRow());
        result.put("dataStartRow", job.getDataStartRow());
        // 标准模板字段（有序），页面据此渲染"标准字段 → 客户列"映射表
        result.put("standardFields", StandardTemplateFields.ORDERED_LABELS);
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
     * 确认列映射。
     *
     * <p>平台化后流程：</p>
     * <ol>
     *   <li>更新 job 的列映射到数据库</li>
     *   <li>可选保存为客户模板</li>
     *   <li>将状态置为 MAPPING（映射已确认），Agent 侧通过 TOOL_SUSPENDED 恢复</li>
     * </ol>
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
        job.setStatus("MAPPING");
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);

        // 2. 保存为客户模板
        if (request.isSaveProfile()) {
            saveProfile(job, request);
        }

        log.info("job {} mapping confirmed, status -> MAPPING", jobUuid);
    }

    /**
     * 保存/更新客户列映射模板（按 customer_code + header_signature 幂等 upsert）。
     *
     * <p>签名必须与 {@code ExcelConvertServiceImpl.inferColumnMapping} 路径 B 的查询口径一致：
     * 即"客户 Excel 表头行"的签名，而不是映射结果里标准字段名的签名。</p>
     */
    private void saveProfile(BomJobDO job, ConfirmMappingRequest request) throws JsonProcessingException {
        String headerSig = resolveHeaderSignature(job, request);
        String mappingJson = objectMapper.writeValueAsString(request.getMappings());

        BomColumnProfileDO existing = profileMapper.selectOne(
            new LambdaQueryWrapper<BomColumnProfileDO>()
                .eq(BomColumnProfileDO::getCustomerCode, job.getCustomerCode())
                .eq(BomColumnProfileDO::getHeaderSignature, headerSig)
                .last("LIMIT 1"));

        if (existing != null) {
            existing.setMapping(mappingJson);
            existing.setAutoConfirm(request.isAutoConfirmNextTime());
            existing.setHeaderRowOffset(request.getHeaderRow());
            existing.setUpdatedAt(LocalDateTime.now());
            profileMapper.updateById(existing);
            job.setProfileId(existing.getId());
            jobMapper.updateById(job);
            log.info("updated column profile {} for customer {}", existing.getId(), job.getCustomerCode());
            return;
        }

        BomColumnProfileDO profile = new BomColumnProfileDO();
        profile.setTenantId(job.getTenantId());
        profile.setCustomerCode(job.getCustomerCode());
        profile.setProfileName(job.getCustomerCode() + "-auto");
        profile.setHeaderSignature(headerSig);
        profile.setHeaderRowOffset(request.getHeaderRow());
        profile.setMapping(mappingJson);
        profile.setAutoConfirm(request.isAutoConfirmNextTime());
        profile.setSource("AGENT");
        profile.setCreatedBy(StpUtil.getLoginIdAsString());
        profile.setCreatedAt(LocalDateTime.now());
        profile.setUpdatedAt(LocalDateTime.now());

        profileMapper.insert(profile);
        job.setProfileId(profile.getId());
        jobMapper.updateById(job);
        log.info("saved column profile {} for customer {}", profile.getId(), job.getCustomerCode());
    }

    /**
     * 计算客户表头签名：优先取用户确认的表头行对应的候选表头；
     * 取不到（旧任务 progress 为空）时退化为解析阶段记录的签名，最后才用映射到的客户列名。
     */
    private String resolveHeaderSignature(BomJobDO job, ConfirmMappingRequest request) {
        try {
            if (job.getProgress() != null && !job.getProgress().isBlank()) {
                Map<String, Object> progress = objectMapper.readValue(
                    job.getProgress(), new TypeReference<Map<String, Object>>() {});

                Object rawCandidates = progress.get("headerCandidates");
                if (rawCandidates != null) {
                    List<ExcelParseResult.HeaderCandidate> candidates = objectMapper.convertValue(
                        rawCandidates, new TypeReference<List<ExcelParseResult.HeaderCandidate>>() {});
                    List<ExcelParseResult.HeaderCandidate> sameRow = candidates.stream()
                        .filter(c -> c.getHeaderRow() == request.getHeaderRow()
                            && c.getColumns() != null && !c.getColumns().isEmpty())
                        .toList();
                    if (!sameRow.isEmpty()) {
                        // 多个 sheet 同一表头行时，优先取当前 sheet
                        Integer sheetIdx = resolveSheetIndex(progress, job.getSheetName());
                        ExcelParseResult.HeaderCandidate picked = sameRow.stream()
                            .filter(c -> sheetIdx != null && c.getSheetIndex() == sheetIdx)
                            .findFirst().orElse(sameRow.get(0));
                        return StandardTemplateFields.computeSignature(picked.getColumns());
                    }
                }

                Object colInfo = progress.get("columnMapping");
                if (colInfo instanceof Map<?, ?> m && m.get("headerSignature") instanceof String s
                        && !s.isBlank() && Objects.equals(request.getHeaderRow(), job.getHeaderRow())) {
                    return s;
                }
            }
        } catch (Exception e) {
            log.warn("resolve header signature from progress failed, job={}", job.getJobUuid(), e);
        }
        return StandardTemplateFields.computeSignature(new ArrayList<>(request.getMappings().values()));
    }

    @SuppressWarnings("unchecked")
    private Integer resolveSheetIndex(Map<String, Object> progress, String sheetName) {
        if (sheetName == null || !(progress.get("sheets") instanceof List<?> sheets)) {
            return null;
        }
        for (Object o : sheets) {
            if (o instanceof Map<?, ?> m && sheetName.equals(m.get("name"))
                    && m.get("index") instanceof Number n) {
                return n.intValue();
            }
        }
        return null;
    }

    private BomJobDO findJob(String jobUuid) {
        BomJobDO job = jobMapper.selectOne(
            new LambdaQueryWrapper<BomJobDO>()
                .eq(BomJobDO::getJobUuid, jobUuid));
        if (job == null) throw new IllegalArgumentException("任务不存在: " + jobUuid);
        return job;
    }
}
