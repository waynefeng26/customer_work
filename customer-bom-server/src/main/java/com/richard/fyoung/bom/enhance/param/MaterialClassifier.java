package com.richard.fyoung.bom.enhance.param;

import java.util.List;

/**
 * 物料智能分类服务抽象。
 * <p>P4 提供 LLM 实现（{@link LlmMaterialClassifier}），
 * P5+ 可引入 Jev 加速实现替换。</p>
 */
public interface MaterialClassifier {

    /**
     * 批量分类 + 参数抽取。
     *
     * @param requests 每条包含：描述、封装、L4 候选列表
     * @return 分类结果列表（与 requests 一一对应）
     */
    List<ClassificationResult> classifyBatch(List<ClassificationRequest> requests);
}
