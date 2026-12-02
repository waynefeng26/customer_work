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

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 客户编码 */
    private String customerCode;

    /** 规则类型：default 默认规则 / special 特殊规则 */
    private String ruleType;

    /** 集团简称 */
    private String groupAbbreviation;

    /** 客户物料编码（匹配键 1） */
    private String custMaterialNo;

    /** 归一化后的 MPN（匹配键 2） */
    private String mpnNorm;

    /** 描述+封装的哈希值（匹配键 3，SHA-1） */
    private String descHash;

    /** L4 分类编码 */
    private String level4Code;

    /** 审核确认的物料编码 */
    private String materialCode;

    /** 审核决策：CONFIRM 确认 / PICK 改选 / SPECIFY 人工指定 */
    private String decision;

    /** 系统原推荐的物料编码 */
    private String originalCode;

    /** 系统原推荐的匹配来源（见 MatchSource） */
    private String originalSource;

    /** 沉淀来源的转换任务 ID（关联 bom_job.id） */
    private Long jobId;

    /** 审核人工号 */
    private String reviewerId;

    /** 审核确认时间 */
    private LocalDateTime confirmedAt;

    /** 是否有效：false 已失效 / true 有效（失效记录不再被第 0 级复用） */
    private Boolean isValid;

    /** 失效原因 */
    private String invalidReason;
}
