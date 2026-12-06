package com.richard.fyoung.bom.agent.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 创建 BOM 转换任务。
 *
 * <p>在平台化场景中，用户先通过 REST API 上传文件获得 fileUuid，
 * 然后 Agent 在对话中调用此工具创建转换任务。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BomJobCreationTool {

    private final BomJobMapper jobMapper;
    private final BomFileMapper fileMapper;
    private final BomProperties bomProperties;
    private final ObjectMapper objectMapper;

    @Tool(name = BomToolNames.CREATE_BOM_JOB, description = "创建 BOM 转换任务。"
        + "需要用户先通过页面上传文件获得 fileUuid，然后提供客户编码、项目号等参数。"
        + "返回新创建的任务 ID（jobId）和任务 UUID。")
    public String createBomJob(
            @ToolParam(name = "fileUuid", description = "已上传文件的 UUID") String fileUuid,
            @ToolParam(name = "customerCode", description = "客户编码") String customerCode,
            @ToolParam(name = "projectNo", description = "项目号（可选）") String projectNo,
            @ToolParam(name = "bomType", description = "BOM 类型：OEM 或 ODM，默认 OEM") String bomType,
            @ToolParam(name = "dept", description = "部门编号，默认 2") String dept,
            @ToolParam(name = "sessionId", description = "智能体会话 ID") String sessionId,
            @ToolParam(name = "tenantId", description = "租户 ID") String tenantId,
            @ToolParam(name = "ownerId", description = "任务发起人 ID") String ownerId) {

        try {
            BomFileDO file = fileMapper.selectOne(
                new LambdaQueryWrapper<BomFileDO>()
                    .eq(BomFileDO::getFileUuid, fileUuid));
            if (file == null) {
                return errorResult("文件不存在: " + fileUuid);
            }

            String jobUuid = UUID.randomUUID().toString();
            BomJobDO job = new BomJobDO();
            job.setJobUuid(jobUuid);
            job.setTenantId(tenantId != null ? tenantId : "default");
            job.setOwnerId(ownerId != null ? ownerId : "system");
            job.setOwnerDept(dept != null ? dept : "2");
            job.setSessionId(sessionId);
            job.setCustomerCode(customerCode);
            job.setProjectNo(projectNo);
            job.setBomType(bomType != null ? bomType : "OEM");
            job.setSourceFileId(file.getId());

            Map<String, Object> options = new LinkedHashMap<>();
            options.put("dept", dept != null ? dept : "2");
            options.put("material_status", "CA,AP");
            options.put("enable_param_match", bomProperties.isEnableParamMatch());
            options.put("enable_cross_check", bomProperties.isEnableCrossCheck());
            job.setOptions(objectMapper.writeValueAsString(options));

            job.setStatus("CREATED");
            job.setProgress("{}");
            job.setStats("{}");
            job.setCreatedAt(LocalDateTime.now());
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.insert(job);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("jobId", job.getId());
            result.put("jobUuid", jobUuid);
            result.put("customerCode", customerCode);
            result.put("projectNo", projectNo);
            result.put("fileUuid", fileUuid);
            result.put("fileName", file.getOriginalName());
            result.put("currentStatus", "CREATED");
            result.put("nextAction", "调用 parse_bom_file 开始解析文件");

            log.info("job created via MCP: uuid={}, customer={}, file={}",
                jobUuid, customerCode, fileUuid);
            return objectMapper.writeValueAsString(result);

        } catch (Exception e) {
            log.error("createBomJob failed", e);
            return errorResult("创建任务失败: " + e.getMessage());
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
