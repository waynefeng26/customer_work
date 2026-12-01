package com.richard.fyoung.bom.enhance.param;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * L4 分类 + 参数抽取请求。
 */
@Data
@Builder
public class ClassificationRequest {

    /** 行标识（透传） */
    private String extRowId;

    /** 描述/规格 */
    private String description;

    /** 封装 */
    private String wrapper;

    /** 客户物料名称 */
    private String custMaterialName;

    /** L4 候选：code → name，≤10 个 */
    private Map<String, String> l4Candidates;
}
