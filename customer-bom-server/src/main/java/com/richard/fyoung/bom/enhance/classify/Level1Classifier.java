package com.richard.fyoung.bom.enhance.classify;

import com.richard.fyoung.bom.enhance.param.ClassificationRequest;

import java.util.List;

/**
 * L1 大类分类器。
 * <p>独立于 L4 分类，将物料描述分到 25 个可配大类之一。
 * Jev 实现优先，LLM 实现作为降级。</p>
 */
public interface Level1Classifier {

    /**
     * 批量判断 L1 分类。
     * @param requests 每行包含 description, wrapper, custMaterialName
     * @return 每行的 L1 分类结果
     */
    List<Level1Result> classifyLevel1Batch(List<ClassificationRequest> requests);
}
