package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

/** Agent 增强后的综合结果行（bom_match_result）。 */
@Data
@TableName("bom_match_result")
public class BomMatchResultDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long jobId;
    /** 现有服务中行的标识 */
    private String extRowId;
    /** 同一行的第几个结果 */
    private Integer seq;
    private String materialCode;
    private Long candidateId;
    private String source;
    private BigDecimal score;
    /** MAIN / ALT */
    private String major;
    /** 0 未匹配 / 1 已匹配 */
    private Integer matchStatus;
    /** GREEN / YELLOW / ORANGE / RED / GRAY */
    private String riskLevel;
    /** JSON: 原因代码数组 */
    private String reasonCodes;
    private String reasonText;
    /** JSON */
    private String altCandidates;
    /** JSON */
    private String filteredOut;
    private String reviewDecision;
    private String finalMaterialCode;
    /** 审核备注 */
    private String reviewerComment;

    // P3 冗余客户侧字段（ASSEMBLING 从 EarlyBomRow 填充，供历史沉淀使用）
    private String custMaterialNo;
    private String mpnA;
    private String description;
    private String wrapper;

    // P5 增强层字段
    /** MPN 归一化结果 */
    private String mpnNorm;
    /** 交叉校验状态：PASS / WARN / FAIL / SKIPPED */
    private String crossCheckStatus;
    /** JSON: 交叉校验详情 */
    private String crossCheckDetail;
}
