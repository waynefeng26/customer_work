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
}
