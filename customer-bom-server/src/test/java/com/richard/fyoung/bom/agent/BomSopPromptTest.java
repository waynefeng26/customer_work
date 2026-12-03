package com.richard.fyoung.bom.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SOP 提示词契约测试。
 *
 * <p>防止 SOP 被"顺手优化"时破坏关键约束。
 * prompt 变更走 admin 管道（评测集回归 → 发布门禁），这里只校验结构性契约。</p>
 */
class BomSopPromptTest {

    @Test
    void sop_notBlank() {
        assertNotNull(BomSopPrompt.SOP);
        assertFalse(BomSopPrompt.SOP.isBlank());
    }

    @Test
    void sop_containsAllFourToolNames() {
        String sop = BomSopPrompt.SOP;
        assertTrue(sop.contains("parse_bom_file"), "SOP 应包含 parse_bom_file 工具引用");
        assertTrue(sop.contains("run_deterministic_match"), "SOP 应包含 run_deterministic_match 工具引用");
        assertTrue(sop.contains("run_ai_enhancement"), "SOP 应包含 run_ai_enhancement 工具引用");
        assertTrue(sop.contains("generate_review_workbook"), "SOP 应包含 generate_review_workbook 工具引用");
    }

    @Test
    void sop_containsFiveSteps() {
        String sop = BomSopPrompt.SOP;
        assertTrue(sop.contains("步骤 1"), "SOP 应包含步骤 1");
        assertTrue(sop.contains("步骤 2"), "SOP 应包含步骤 2");
        assertTrue(sop.contains("步骤 3"), "SOP 应包含步骤 3");
        assertTrue(sop.contains("步骤 4"), "SOP 应包含步骤 4");
        assertTrue(sop.contains("步骤 5"), "SOP 应包含步骤 5");
    }

    @Test
    void sop_containsBranchDecisionPoints() {
        String sop = BomSopPrompt.SOP;
        // 步骤 1 的映射分叉
        assertTrue(sop.contains("autoConfirm"), "SOP 应包含自动确认分叉判据");
        assertTrue(sop.contains("MAPPING_PENDING") || sop.contains("暂停等待用户确认"),
            "SOP 应包含等待用户确认的指引");
        // 步骤 3 的 AI 增强分叉
        assertTrue(sop.contains("unmatchedRows"), "SOP 应包含 AI 增强分叉判据");
        assertTrue(sop.contains("enableParamMatch"), "SOP 应包含参数匹配配置引用");
    }

    @Test
    void sop_containsProhibitions() {
        String sop = BomSopPrompt.SOP;
        assertTrue(sop.contains("禁止"), "SOP 应包含禁止事项");
    }

    @Test
    void sop_containsExceptionHandling() {
        String sop = BomSopPrompt.SOP;
        assertTrue(sop.contains("异常处理"), "SOP 应包含异常处理指南");
    }

    @Test
    void contextTemplate_notBlank() {
        assertNotNull(BomSopPrompt.CONTEXT_TEMPLATE);
        assertFalse(BomSopPrompt.CONTEXT_TEMPLATE.isBlank());
    }

    @Test
    void contextTemplate_containsPlaceholders() {
        String template = BomSopPrompt.CONTEXT_TEMPLATE;
        assertTrue(template.contains("{jobUuid}"), "模板应包含 jobUuid 占位符");
        assertTrue(template.contains("{customerCode}"), "模板应包含 customerCode 占位符");
        assertTrue(template.contains("{currentStatus}"), "模板应包含 currentStatus 占位符");
        assertTrue(template.contains("{completedSteps}"), "模板应包含 completedSteps 占位符");
    }
}
