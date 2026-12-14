package com.richard.fyoung.bom.agent.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.client.BomServiceClient;
import com.richard.fyoung.bom.client.BomServiceException;
import com.richard.fyoung.bom.domain.enums.ErrorKind;
import com.richard.fyoung.bom.service.JobFailureService;
import com.richard.fyoung.bom.client.dto.BomStatusResponse;
import com.richard.fyoung.bom.client.dto.CreateBomRequest;
import com.richard.fyoung.bom.client.dto.EarlyBomPageResponse;
import com.richard.fyoung.bom.client.dto.EarlyBomQuery;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.convert.ColumnMappingResult;
import com.richard.fyoung.bom.convert.ExcelConvertService;
import com.richard.fyoung.bom.domain.dto.JobOptionsSnapshot;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.domain.entity.BomMatchResultDO;
import com.richard.fyoung.bom.enhance.MpnNormEnhancer;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.bom.mapper.BomMatchResultMapper;
import com.richard.fyoung.customerwork.data.attachment.AttachmentFileStorage;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 复合工具：格式转换 + 确定性匹配 + 结果拉取（对应原 MATCHING_DET + ASSEMBLING 步骤）。
 *
 * <p>将原 {@code MappingStepHandler}（确认后格式转换）、{@code MatchingDetStepHandler}（轮询匹配服务）
 * 和 {@code AssemblingStepHandler}（拉取结果）的确定性逻辑合并为一次工具调用。</p>
 *
 * <p>内部全部是确定性代码，零 LLM 调用：
 * 格式转换 → 上传 MinIO → 调用匹配服务 → 轮询等待 → 拉取结果 → 写入 bom_match_result。</p>
 *
 * <p>返回结构化匹配统计，供主 Agent 决策是否启动 AI 增强。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomMatchPipelineTool {

    private final ExcelConvertService excelConvertService;
    private final BomServiceClient bomServiceClient;
    private final BomJobMapper jobMapper;
    private final BomFileMapper fileMapper;
    private final BomMatchResultMapper resultMapper;
    private final MpnNormEnhancer mpnNormEnhancer;
    private final BomProperties bomProperties;
    private final AttachmentFileStorage fileStorage;
    private final ObjectMapper objectMapper;
    private final JobFailureService failureService;

    private static final String MATCH_FAILED_STEP = "MATCHING_DET";
    private static final int POLL_INTERVAL_MS = 5000;
    private static final int MAX_POLLS = 200;
    /** 每 N 次轮询刷新一次 updated_at（约 30 秒） */
    private static final int TOUCH_EVERY_POLLS = 6;
    private static final int PAGE_SIZE = 500;

    @Tool(name = BomToolNames.RUN_DETERMINISTIC_MATCH, description = "执行确定性匹配全流程。"
        + "内部完成：将客户 Excel 转换为标准模板格式 → 上传到 MinIO → "
        + "调用现有 BOM 匹配服务（Level 1~3：编码映射/MPN/AVL）→ 轮询等待完成 → "
        + "拉取匹配结果写入数据库。"
        + "返回匹配统计（总行数、已匹配数、未匹配数），用于决策是否启动 AI 增强。"
        + "此工具仅在列映射已确认后调用。"
        + "若上次执行失败（任务状态 FAILED、failedStep=MATCHING_DET），问题排除后直接再次调用本工具即可续跑，"
        + "无需新建任务或重新上传文件；匹配服务侧已生成的记录会被复用。")
    public String runDeterministicMatch(
            @ToolParam(name = "jobId", description = "BOM 转换任务 ID") Long jobId) {

        BomJobDO job = jobMapper.selectById(jobId);
        if (job == null) {
            return errorResult("任务不存在: " + jobId);
        }

        // 前置条件校验；任务处于 FAILED(MATCHING_DET) 时在这里原子地恢复到入口状态后续跑
        String preconditionError = failureService.enter(job, BomToolNames.RUN_DETERMINISTIC_MATCH);
        if (preconditionError != null) {
            return errorResult(preconditionError);
        }

        try {
            // ========== 阶段 A：格式转换 + 上传 + 触发匹配服务（已触发且远端有效则复用） ==========
            job.setStatus("MATCHING_DET");
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            ensureRemoteBom(job);

            // ========== 阶段 B：轮询匹配状态 ==========
            String bomId = job.getExtJobId();
            BomStatusResponse statusResp = null;
            boolean done = false;
            for (int i = 0; i < MAX_POLLS; i++) {
                statusResp = bomServiceClient.getConvertStatus(bomId);
                int status = statusResp.getTransformHrtBom() != null ? statusResp.getTransformHrtBom() : 1;
                if (status == 0) {
                    log.info("job {} matching completed at poll {}", job.getJobUuid(), i + 1);
                    done = true;
                    break;
                }
                if (status == 2) {
                    // 匹配服务侧已判定失败：该 bomId 不可复用，续跑需重新创建
                    return fail(job, ErrorKind.NEEDS_FIX,
                        "匹配服务转换失败 (transformHrtBom=2)，请检查客户 BOM 数据或匹配服务日志", true);
                }
                Thread.sleep(POLL_INTERVAL_MS);
                if (i % TOUCH_EVERY_POLLS == TOUCH_EVERY_POLLS - 1) {
                    touchJob(job);
                }
            }

            if (!done) {
                // 保留 extJobId：续跑时可直接继续轮询，不重复创建
                return fail(job, ErrorKind.RETRYABLE, "匹配服务超时（轮询 " + MAX_POLLS + " 次）", false);
            }

            String importNo = statusResp.getImportNo();
            if (importNo == null || importNo.isBlank()) {
                return fail(job, ErrorKind.NEEDS_FIX, "匹配完成但 importNo 为空", true);
            }

            // ========== 阶段 C：拉取结果 + 写入数据库 ==========
            // 幂等：先清理旧结果
            resultMapper.delete(new LambdaQueryWrapper<BomMatchResultDO>()
                .eq(BomMatchResultDO::getJobId, job.getId()));

            List<BomMatchResultDO> allResults = new ArrayList<>();
            int pageNo = 1;
            long totalFetched = 0;
            long expectedTotal = Long.MAX_VALUE;

            while (totalFetched < expectedTotal) {
                EarlyBomQuery query = EarlyBomQuery.builder()
                    .custNo(job.getCustomerCode())
                    .importNo(importNo)
                    .pageNo(pageNo).pageSize(PAGE_SIZE)
                    .build();
                EarlyBomPageResponse page = bomServiceClient.getEarlyBomList(query);
                if (page == null || page.getResult() == null
                        || page.getResult().getRecords() == null
                        || page.getResult().getRecords().isEmpty()) {
                    break;
                }
                expectedTotal = page.getResult().getTotal();
                for (EarlyBomPageResponse.EarlyBomRow row : page.getResult().getRecords()) {
                    allResults.add(convertRow(job, row));
                }
                totalFetched += page.getResult().getRecords().size();
                pageNo++;
            }

            // 批量写入（BaseMapper#insert(Collection)，内部按 1000 行分块 flush+commit）
            resultMapper.insert(allResults);

            // ========== 阶段 D：统计 + 返回结构化结果 ==========
            long matchedRows = allResults.stream().filter(r -> r.getMatchStatus() == 1).count();
            long unmatchedRows = allResults.size() - matchedRows;
            long greenRows = allResults.stream().filter(r -> "GREEN".equals(r.getRiskLevel())).count();
            long grayRows = allResults.stream().filter(r -> "GRAY".equals(r.getRiskLevel())).count();

            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put("totalRows", allResults.size());
            stats.put("matchedRows", matchedRows);
            stats.put("unmatchedRows", unmatchedRows);
            stats.put("importNo", importNo);
            stats.put("greenRows", greenRows);
            stats.put("grayRows", grayRows);
            job.setStats(objectMapper.writeValueAsString(stats));
            job.setExtResultSynced(true);
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);

            // 返回给主 Agent 的结构化事实
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", jobId);
            result.put("totalRows", allResults.size());
            result.put("matchedRows", matchedRows);
            result.put("unmatchedRows", unmatchedRows);
            result.put("greenRows", greenRows);
            result.put("grayRows", grayRows);
            result.put("matchRate", allResults.isEmpty() ? 0
                : String.format("%.1f%%", matchedRows * 100.0 / allResults.size()));
            result.put("enableParamMatch", bomProperties.isEnableParamMatch());
            result.put("enableCrossCheck", bomProperties.isEnableCrossCheck());

            log.info("job {} deterministic match done: total={}, matched={}, unmatched={}",
                job.getJobUuid(), allResults.size(), matchedRows, unmatchedRows);

            return objectMapper.writeValueAsString(result);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fail(job, ErrorKind.RETRYABLE, "确定性匹配被中断", false);
        } catch (Exception e) {
            log.error("runDeterministicMatch failed for job {}", job.getJobUuid(), e);
            // 工具失败必须把任务落到 FAILED 并记录失败步骤，否则任务会一直停在 MATCHING_DET 且无法续跑
            return fail(job, JobFailureService.classify(e), "确定性匹配失败: " + e.getMessage(), false);
        }
    }

    private String fail(BomJobDO job, ErrorKind kind, String message, boolean clearExtJobId) {
        return failureService.fail(job, MATCH_FAILED_STEP, kind, message, clearExtJobId);
    }

    /**
     * 确保匹配服务侧存在一条可用的转换记录（job.extJobId）。
     *
     * <ul>
     *   <li>已有 extJobId：先向匹配服务核实——记录存在且未失败就复用（继续轮询）；不存在 / 已失败则清空重建；</li>
     *   <li>无 extJobId：转换标准 Excel → 经 jeecg 上传接口上传 → 预分配 id 并<b>先落库</b>再调用 add。
     *       先落库是为了 add 超时（不知道有没有成功）时，续跑仍能凭 id 查询核实，不会重复创建。</li>
     * </ul>
     */
    private void ensureRemoteBom(BomJobDO job) throws Exception {
        String existing = job.getExtJobId();
        if (existing != null && !existing.isBlank()) {
            Optional<BomStatusResponse> remote = bomServiceClient.findConvertStatus(existing);
            if (remote.isPresent() && !Integer.valueOf(2).equals(remote.get().getTransformHrtBom())) {
                log.info("job {} reuse matching service record bomId={} (transformHrtBom={})",
                    job.getJobUuid(), existing, remote.get().getTransformHrtBom());
                return;
            }
            log.info("job {} matching service record bomId={} {}, recreate", job.getJobUuid(), existing,
                remote.isPresent() ? "failed" : "not found");
            clearExtJobId(job);
        }

        // 读取源文件 + 重建列映射 + 转换为标准模板
        BomFileDO sourceFile = fileMapper.selectById(job.getSourceFileId());
        byte[] sourceBytes = fileStorage.read(sourceFile.getStoragePath());

        ColumnMappingResult colMapping = new ColumnMappingResult();
        colMapping.setMapping(objectMapper.readValue(
            job.getColumnMapping(), new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {}));
        colMapping.setHeaderRow(job.getHeaderRow());
        colMapping.setSheetIndex(0);

        byte[] convertedExcel = excelConvertService.convert(
            new ByteArrayInputStream(sourceBytes), sourceFile.getOriginalName(), colMapping);

        // 上传到匹配服务自己的存储：它按 URL 匿名下载，必须是它能访问的地址
        String fileUrl = bomServiceClient.uploadTempFile("bom_standard_" + job.getJobUuid() + ".xlsx", convertedExcel);

        String bomId = BomServiceClient.newBomId();
        job.setExtJobId(bomId);
        jobMapper.updateById(job);

        JobOptionsSnapshot options = JobOptionsSnapshot.parse(job.getOptions(), objectMapper);
        CreateBomRequest request = options.applyTo(CreateBomRequest.builder()
                .id(bomId)
                .custId(job.getCustomerCode())
                .projectNo(job.getProjectNo())
                .importFilePath(fileUrl)
                .transformTemplateId(bomProperties.getTransformTemplateId()))
            .build();

        try {
            bomServiceClient.createCustomerBom(request);
        } catch (BomServiceException e) {
            // 已拿到下游响应 = 下游明确拒绝（Excel 校验先于落库），不会留下记录，不保留 id；
            // 超时等无响应的异常不在此处理，id 保留供续跑核实
            clearExtJobId(job);
            throw e;
        }
        log.info("job {} triggered matching service: bomId={}", job.getJobUuid(), bomId);
    }

    private void clearExtJobId(BomJobDO job) {
        jobMapper.update(null, new LambdaUpdateWrapper<BomJobDO>()
            .eq(BomJobDO::getId, job.getId())
            .set(BomJobDO::getExtJobId, null));
        job.setExtJobId(null);
    }

    /** 轮询期间定期刷新 updated_at，让「无进展 = 被中断」的判断不会误伤仍在运行的任务。 */
    private void touchJob(BomJobDO job) {
        try {
            jobMapper.update(null, new LambdaUpdateWrapper<BomJobDO>()
                .eq(BomJobDO::getId, job.getId())
                .eq(BomJobDO::getStatus, "MATCHING_DET")
                .set(BomJobDO::getUpdatedAt, LocalDateTime.now()));
        } catch (Exception e) {
            log.warn("touch job {} failed: {}", job.getJobUuid(), e.getMessage());
        }
    }

    private BomMatchResultDO convertRow(BomJobDO job, EarlyBomPageResponse.EarlyBomRow row) {
        BomMatchResultDO r = new BomMatchResultDO();
        r.setTenantId(job.getTenantId());
        r.setJobId(job.getId());
        r.setExtRowId(row.getId());
        r.setSeq(1);

        boolean matched = row.getStatus() != null && row.getStatus() == 1;
        if (matched) {
            r.setMaterialCode(row.getHetMaterialNo());
            r.setSource(row.getRemarks());
            r.setMatchStatus(1);
            r.setRiskLevel("GREEN");
            r.setReasonCodes("[]");
        } else {
            r.setMatchStatus(0);
            r.setRiskLevel("GRAY");
            r.setReasonCodes("[\"UNMATCHED_L123\"]");
            r.setReasonText("Level 1~3 确定性匹配未命中，待 AI 增强");
        }
        r.setMajor(row.getMajor() != null ? row.getMajor() : "MAIN");
        r.setCustMaterialNo(row.getCustMaterialNo());
        r.setMpnA(row.getMpnA());
        r.setDescription(row.getDescription());
        r.setWrapper(row.getWrapper());
        r.setMpnNorm(mpnNormEnhancer.normalizeMpn(row.getMpnA()));
        return r;
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
