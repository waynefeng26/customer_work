package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** LLM 调用记录与计量（bom_llm_call）。 */
@Data
@TableName("bom_llm_call")
public class BomLlmCallDO {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 所属转换任务 ID（关联 bom_job.id，离线调用为空） */
    private Long jobId;

    /** 调用发起人工号 */
    private String ownerId;

    /** LLM 调用节点：COLUMN_MAPPING / L4_PARAM / ADJUDICATE / EXPLAIN / OFFLINE_BACKFILL / JEV_L1_CLASSIFY / JEV_L4_CLASSIFY（见 LlmNode） */
    private String node;

    /** 使用的模型名称 */
    private String model;

    /** 提示词版本 */
    private String promptVersion;

    /** 本次调用的批大小（行数） */
    private Integer batchSize;

    /** 输入 Token 数 */
    private Integer inputTokens;

    /** 输出 Token 数 */
    private Integer outputTokens;

    /** 调用耗时（毫秒） */
    private Integer latencyMs;

    /** 第几次尝试（重试计数） */
    private Integer attempt;

    /** 调用结果：OK 成功 / SCHEMA_ERROR 输出格式不符 / TIMEOUT 超时 / API_ERROR 接口错误 */
    private String status;

    /** 请求摘要（JSON） */
    private String requestDigest;

    /** 模型响应原文 */
    private String responseText;

    /** 创建时间 */
    private LocalDateTime createdAt;
}
