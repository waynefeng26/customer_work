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

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户标识 */
    private String tenantId;

    /** 所属转换任务 ID（关联 bom_job.id） */
    private Long jobId;

    /** 现有服务中行的标识 */
    private String extRowId;

    /** 候选物料编码 */
    private String materialCode;

    /** 候选来源：HISTORY 历史 / PARAM 参数匹配 / KEYWORD 关键词（见 MatchSource） */
    private String source;

    /** 命中依据详情（JSON） */
    private String sourceDetail;

    /** 基础得分（0~100） */
    private BigDecimal baseScore;

    /** 等价组编号（参数签名相同的候选归为同组，1 起，按最高分降序） */
    private Integer equivGroup;

    /** 参数匹配逐属性对照（JSON） */
    private String attrDiff;

    /** 创建时间 */
    private LocalDateTime createdAt;
}
