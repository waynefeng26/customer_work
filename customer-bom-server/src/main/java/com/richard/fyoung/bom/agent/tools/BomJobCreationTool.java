package com.richard.fyoung.bom.agent.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.bom.agent.BomToolNames;
import com.richard.fyoung.bom.config.BomProperties;
import com.richard.fyoung.bom.domain.dto.JobFormOptions;
import com.richard.fyoung.bom.domain.dto.JobOptionsSnapshot;
import com.richard.fyoung.bom.domain.entity.BomFileDO;
import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.mapper.BomFileMapper;
import com.richard.fyoung.bom.mapper.BomJobMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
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
        + "用户通过表单提交参数后，再次调用此工具并传入表单 JSON 中的所有字段即可创建任务。")
    public String createBomJob(
            @ToolParam(name = "fileUuid", required = false,
                description = "已上传文件的 UUID，由表单提交后提供") String fileUuid,
            @ToolParam(name = "customerCode", required = false,
                description = "客户编号，由表单提交后提供") String customerCode,
            @ToolParam(name = "projectNo", required = false,
                description = "项目编号，可选") String projectNo,
            @ToolParam(name = "bomType", required = false,
                description = "BOM 类型：OEM 或 ODM，默认 OEM") String bomType,
            @ToolParam(name = "dept", required = false,
                description = "所属部门：2=10-传统家电，1=20-汽车电子；默认 2") String dept,
            @ToolParam(name = "custVersionNo", required = false,
                description = "客户版本号，可选") String custVersionNo,
            @ToolParam(name = "remark", required = false,
                description = "备注，可选") String remark,
            @ToolParam(name = "materialStatus", required = false,
                description = "物料状态，多个用英文逗号分隔：CA=试产，AP=批量，YF=研发，NA=测试；默认 CA,AP") String materialStatus,
            @ToolParam(name = "mergeTags", required = false,
                description = "合并位号：1=是，0=否，2=是但物料等级不同的不合并；默认 1") String mergeTags,
            @ToolParam(name = "excludeCustomerSupply", required = false,
                description = "过滤客供料：1/true=是，0/false=否；默认是") String excludeCustomerSupply,
            @ToolParam(name = "excludeLoa", required = false,
                description = "过滤客户专用料标识：1/true=是，0/false=否；默认是") String excludeLoa,
            @ToolParam(name = "amlMatchBrand", required = false,
                description = "AVL 匹配需要匹配品牌：1/true=是，0/false=否；默认否") String amlMatchBrand,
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

        JobOptionsSnapshot options;
        try {
            options = JobOptionsSnapshot.ofStrict(dept, materialStatus, mergeTags,
                    excludeCustomerSupply, excludeLoa, amlMatchBrand, custVersionNo, remark)
                .toBuilder()
                .enableParamMatch(bomProperties.isEnableParamMatch())
                .enableCrossCheck(bomProperties.isEnableCrossCheck())
                .build();
        } catch (IllegalArgumentException e) {
            return errorResult(e.getMessage());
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
            job.setTenantId(resolveTenantId(tenantId));
            job.setOwnerId(ownerId != null ? ownerId : "system");
            job.setOwnerDept(options.getDept());
            job.setSessionId(sessionId);
            job.setCustomerCode(customerCode.trim());
            job.setProjectNo(projectNo == null || projectNo.isBlank() ? null : projectNo.trim());
            job.setBomType(bomType != null && !bomType.isBlank() ? bomType : "OEM");
            job.setSourceFileId(file.getId());
            job.setOptions(objectMapper.writeValueAsString(options.toMap()));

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
            result.put("customerCode", job.getCustomerCode());
            result.put("projectNo", job.getProjectNo());
            result.put("fileUuid", fileUuid);
            result.put("fileName", file.getOriginalName());
            result.put("dept", options.deptEnum().label());
            result.put("materialStatus", options.getMaterialStatus());
            result.put("currentStatus", "CREATED");
            result.put("nextAction", "调用 parse_bom_file 开始解析文件");

            log.info("job created via MCP: uuid={}, customer={}, file={}, options={}",
                jobUuid, customerCode, fileUuid, options);
            return objectMapper.writeValueAsString(result);

        } catch (Exception e) {
            log.error("createBomJob failed", e);
            return errorResult("创建任务失败: " + e.getMessage());
        }
    }

    /**
     * 解析任务归属租户，保证落库的 {@code tenant_id} 永不为 null / 空串。
     *
     * <p>优先级：当前 {@link TenantContext}（MCP 入口 {@code wrapWithTenant} 已按注入的 tenantId 设置，
     * 也是 SQL 租户拦截器实际使用的值，二者必须一致）→ 工具入参 tenantId → 系统保留租户 default。
     * 只判 {@code != null} 不够：模型可能显式传 {@code ""}，会把空串写进租户列。</p>
     */
    private static String resolveTenantId(String tenantIdParam) {
        String fromContext = TenantContext.get();
        if (fromContext != null && !fromContext.isBlank()) {
            return fromContext;
        }
        if (tenantIdParam != null && !tenantIdParam.isBlank()) {
            return TenantContext.canonicalizeTenantId(tenantIdParam.trim());
        }
        return TenantContext.DEFAULT;
    }

    /**
     * 返回表单请求标记。admin-server 侧的 McpFormBridgeMiddleware 检测到
     * {@code __formRequired=true} 后抛 ToolSuspendException，前端据此渲染
     * BomJobCreationForm 表单组件。
     *
     * <p>载荷带上 {@code options}（部门 / 物料状态下拉）与 {@code defaults}（表单默认值），
     * 前端无需硬编码部门 key 与料号段的对应关系。</p>
     */
    private String formRequiredResult() {
        JobFormOptions form = JobFormOptions.build();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("__formRequired", true);
        payload.put("formType", "bom_job_creation");
        payload.put("message", "请在表单中填写 BOM 任务信息");
        payload.put("defaults", form.defaults());
        payload.put("options", Map.of("depts", form.depts(), "materialStatuses", form.materialStatuses()));
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            // 序列化固定结构不应失败；兜底给出最小载荷，保证表单仍能弹出
            return "{\"__formRequired\":true,\"formType\":\"bom_job_creation\","
                + "\"message\":\"请在表单中填写 BOM 任务信息\"}";
        }
    }

    private String errorResult(String message) {
        return "{\"success\":false,\"error\":\"" + message.replace("\"", "'") + "\"}";
    }
}
