package com.richard.fyoung.bom.review;

import com.richard.fyoung.bom.domain.entity.BomReviewLineDO;
import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/** 审核工作簿导入结果。 */
@Data
@Builder
public class ImportResult {
    /** 整体是否通过 */
    private boolean valid;
    /** 整体拒绝原因（jobUuid/version 不匹配） */
    private String rejectReason;
    /** 有效审核行 */
    private List<BomReviewLineDO> lines;
    private int totalRows;
    private int validRows;
    private int invalidRows;
    /** 决策为空的行 */
    private int skippedRows;
    /** 校验警告 */
    private List<String> warnings;

    /** 生成摘要 Map（写入 bom_review.summary） */
    public Map<String, Object> summary() {
        return Map.of(
                "totalRows", totalRows,
                "validRows", validRows,
                "invalidRows", invalidRows,
                "skippedRows", skippedRows);
    }
}
