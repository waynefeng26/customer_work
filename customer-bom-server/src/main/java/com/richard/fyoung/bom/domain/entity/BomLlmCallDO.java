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

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long jobId;
    private String ownerId;
    /** COLUMN_MAPPING / L4_PARAM / EXPLAIN */
    private String node;
    private String model;
    private String promptVersion;
    private Integer batchSize;
    private Integer inputTokens;
    private Integer outputTokens;
    private Integer latencyMs;
    private Integer attempt;
    /** OK / SCHEMA_ERROR / TIMEOUT / API_ERROR */
    private String status;
    /** JSON */
    private String requestDigest;
    private String responseText;
    private LocalDateTime createdAt;
}
