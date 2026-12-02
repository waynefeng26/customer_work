package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** L4 判定与参数抽取结果（bom_param_extraction）。 */
@Data
@TableName("bom_param_extraction")
public class BomParamExtractionDO {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 所属转换任务 ID（关联 bom_job.id） */
    private Long jobId;

    /** 现有服务中行的标识 */
    private String extRowId;

    /** 抽取用途：MATCH 参数匹配 / CROSS_CHECK 交叉校验 */
    private String purpose;

    /** 判定的 L4 分类编码 */
    private String level4Code;

    /** L4 判定置信度（0~1） */
    private BigDecimal l4Confidence;

    /** LLM 原始输出的属性（JSON） */
    private String rawAttrs;

    /** 归一化后的属性（JSON） */
    private String normAttrs;

    /** 缺失的硬约束属性代码数组（JSON） */
    private String missingHard;

    /** 对应的 LLM 调用记录 ID（关联 bom_llm_call.id） */
    private Long llmCallId;

    /** 创建时间 */
    private LocalDateTime createdAt;
}
