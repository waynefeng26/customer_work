package com.richard.fyoung.bom.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审核确认沉淀，第 0 级使用（bom_match_history）。 */
@Data
@TableName("bom_match_history")
public class BomMatchHistoryDO {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantId;
    private String customerCode;
    /** default / special */
    private String ruleType;
    private String groupAbbreviation;
    private String custMaterialNo;
    private String mpnNorm;
    private String descHash;
    private String level4Code;
    private String materialCode;
    /** CONFIRM / PICK / SPECIFY */
    private String decision;
    private String originalCode;
    private String originalSource;
    private Long jobId;
    private String reviewerId;
    private LocalDateTime confirmedAt;
    private Boolean isValid;
    private String invalidReason;
}
