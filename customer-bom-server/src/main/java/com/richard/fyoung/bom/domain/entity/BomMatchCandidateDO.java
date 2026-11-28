package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Agent 增强候选：Level 0 历史 / Level 4 参数匹配产出（bom_match_candidate）。 */
@Data
@TableName("bom_match_candidate")
public class BomMatchCandidateDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private Long jobId;
    /** 现有服务中行的标识 */
    private String extRowId;
    private String materialCode;
    /** HISTORY / PARAM / KEYWORD */
    private String source;
    /** JSON: 命中依据 */
    private String sourceDetail;
    private BigDecimal baseScore;
    private Integer equivGroup;
    /** JSON: 参数匹配逐属性对照 */
    private String attrDiff;
    private LocalDateTime createdAt;
}
