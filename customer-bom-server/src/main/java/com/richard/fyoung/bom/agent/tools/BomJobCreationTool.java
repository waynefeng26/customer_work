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
        + "当用户表达创建BOM任务的意图时，必须立即调用此工具（无需携带任何参数），"
        + "系统会自动弹出可视化表单供用户填写文件和参数信息。"
        + "切勿在聊天中询问参数，始终通过调用工具触发表单。"
        + "用户通过表单提交参数后，再次调用此工具并传入所有参数即可创建任务。")
    public String createBomJob(
            @ToolParam(name = "fileUuid", required = false,
                description = "已上传文件的 UUID，由表单提交后提供") String fileUuid,
            @ToolParam(name = "customerCode", required = false,
                description = "客户编码，由表单提交后提供") String customerCode,
            @ToolParam(name = "projectNo", required = false,
                description = "项目号，可选") String projectNo,
            @ToolParam(name = "bomType", required = false,
                description = "BOM 类型：OEM 或 ODM，默认 OEM") String bomType,
            @ToolParam(name = "dept", required = false,
                description = "部门编号，默认 2") String dept,
            @ToolParam(name = "sessionId", required = false,
                description = "智能体会话 ID，由系统自动注入") String sessionId,
            @ToolParam(name = "tenantId", required = false,
                description = "租户 ID，由系统自动注入") String tenantId,
            @ToolParam(name = "ownerId", required = false,
                description = "任务发起人 ID，由系统自动注入") String ownerId) {

        // 缺少必填参数时返回表单请求标记，中间件据此触发 TOOL_SUSPENDED
        if (fileUuid == null || fileUuid.isBlank()
                || customerCode == null || customerCode.isBlank()) {
            return formRequiredResult();
        }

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

    /**
     * 返回表单请求标记。admin-server 侧的 McpFormBridgeMiddleware 检测到
     * {@code __formRequired=true} 后抛 ToolSuspendException，前端据此渲染
     * BomJobCreationForm 表单组件。
     */
    private String formRequiredResult() {
        return "{\"__formRequired\":true,"
            + "\"formType\":\"bom_job_creation\","
            + "\"message\":\"请在表单中填写 BOM 任务信息\","
            + "\"defaults\":{\"bomType\":\"OEM\",\"dept\":\"2\"}}";
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
