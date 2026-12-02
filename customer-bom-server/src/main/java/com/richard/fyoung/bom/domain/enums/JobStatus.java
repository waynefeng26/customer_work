package com.richard.fyoung.bom.domain.enums;

/**
 * 任务状态（对应设计文档 §4.1，对应 bom_job.status）。
 */
public enum JobStatus {
    /** 已创建，等待 worker 开始解析 */
    CREATED,
    /** 解析中：读取客户 Excel、识别 Sheet 与表头 */
    PARSING,
    /** 已解析（预留状态，当前状态机未使用） */
    PARSED,
    /** 列映射推断中：历史模板命中或 LLM 推断客户列与标准模板字段的对应关系 */
    MAPPING,
    /** 待用户确认列映射（等待用户操作，worker 不自动推进） */
    MAPPING_PENDING,
    /** 归一化中（预留状态，当前状态机未使用） */
    NORMALIZING,
    /** 确定性匹配中：调用现有匹配服务完成 L1~L3 匹配并轮询结果 */
    MATCHING_DET,
    /** L4 参数匹配中：对未匹配行做 L4 分类、参数抽取、候选查询与评分 */
    MATCHING_PARAM,
    /** 裁决中：对候选结果做进一步裁决 */
    ADJUDICATING,
    /** 结果组装中：拉取匹配服务结果并写入 bom_match_result */
    ASSEMBLING,
    /** 待审核：结果已就绪，等待审核人下载并回传审核工作簿 */
    REVIEW_READY,
    /** 审核处理中：应用审核决策、历史沉淀、生成最终 BOM */
    REVIEW_PROCESSING,
    /** 已完成（终态，可重新进入审核处理） */
    COMPLETED,
    /** 失败（终态，可从失败步骤重试） */
    FAILED,
    /** 已取消（终态） */
    CANCELLED;

    /** 是否为 worker 自动推进的步骤（非等待用户操作） */
    public boolean isWorkerStep() {
        return switch (this) {
            case PARSING, MAPPING, NORMALIZING, MATCHING_DET, MATCHING_PARAM,
                 ADJUDICATING, ASSEMBLING, REVIEW_PROCESSING -> true;
            default -> false;
        };
    }

    /** 是否为终态 */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
