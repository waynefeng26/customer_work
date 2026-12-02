package com.richard.fyoung.bom.domain.enums;

/**
 * 文件用途（对应 bom_file.purpose）。
 */
public enum FilePurpose {
    /** 客户上传的原始 BOM 文件 */
    SOURCE,
    /** 系统导出的审核工作簿（供审核人填写决策） */
    REVIEW_EXPORT,
    /** 审核人回传的审核工作簿 */
    REVIEW_UPLOAD,
    /** 审核完成后生成的最终 BOM 文件 */
    FINAL_EXPORT
}
