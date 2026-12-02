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

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 所属转换任务 ID（关联 bom_job.id） */
    private Long jobId;

    /** 现有服务中行的标识 */
    private String extRowId;

    /** 同一行的第几个结果（1 为主料，其后为替料） */
    private Integer seq;

    /** 匹配到的物料编码 */
    private String materialCode;

    /** 来源候选 ID（关联 bom_match_candidate.id，现有服务返回的结果为空） */
    private Long candidateId;

    /** 匹配来源（见 MatchSource） */
    private String source;

    /** 匹配得分（0~100） */
    private BigDecimal score;

    /** 主替料标识：MAIN 主料 / ALT 替料 */
    private String major;

    /** 匹配状态：0 未匹配 / 1 已匹配 */
    private Integer matchStatus;

    /** 风险等级：GREEN / YELLOW / ORANGE / RED / GRAY（见 RiskLevel） */
    private String riskLevel;

    /** 原因代码数组（JSON，见 ReasonCode） */
    private String reasonCodes;

    /** 风险原因文字说明 */
    private String reasonText;

    /** 备选候选列表（JSON） */
    private String altCandidates;

    /** 被过滤掉的候选及原因（JSON） */
    private String filteredOut;

    /** 审核决策（见 ReviewDecision） */
    private String reviewDecision;

    /** 审核后最终采用的物料编码 */
    private String finalMaterialCode;

    /** 审核备注 */
    private String reviewerComment;

    // P3 冗余客户侧字段（ASSEMBLING 从 EarlyBomRow 填充，供历史沉淀使用）

    /** 客户物料编码（冗余） */
    private String custMaterialNo;

    /** 客户 MPN（冗余） */
    private String mpnA;

    /** 描述/规格（冗余） */
    private String description;

    /** 封装（冗余） */
    private String wrapper;

    // P5 增强层字段

    /** MPN 归一化结果 */
    private String mpnNorm;

    /** 交叉校验状态：PASS 通过 / WARN 软属性偏差 / FAIL 硬属性冲突 / SKIPPED 跳过 */
    private String crossCheckStatus;

    /** 交叉校验详情（JSON） */
    private String crossCheckDetail;
}
