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

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long jobId;
    /** 现有服务中未匹配行的标识 */
    private String extRowId;
    /** MATCH / CROSS_CHECK */
    private String purpose;
    private String level4Code;
    private BigDecimal l4Confidence;
    /** JSON: LLM 原始输出 */
    private String rawAttrs;
    /** JSON: 归一化后的属性 */
    private String normAttrs;
    /** JSON: 缺失的硬约束属性数组 */
    private String missingHard;
    private Long llmCallId;
    private LocalDateTime createdAt;
}
