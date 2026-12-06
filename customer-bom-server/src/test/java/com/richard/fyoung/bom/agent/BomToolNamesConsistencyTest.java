package com.richard.fyoung.bom.agent;

import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomJobCreationTool;
import com.richard.fyoung.bom.agent.tools.BomJobResultsSummaryTool;
import com.richard.fyoung.bom.agent.tools.BomJobStatusTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import io.agentscope.core.tool.Tool;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 守住"@Tool(name) 与 BomToolNames 常量一致"。
 */
class BomToolNamesConsistencyTest {

    private static final Set<String> ALL_NAMES = Set.of(
        BomToolNames.PARSE_BOM_FILE,
        BomToolNames.RUN_DETERMINISTIC_MATCH,
        BomToolNames.RUN_AI_ENHANCEMENT,
        BomToolNames.GENERATE_REVIEW_WORKBOOK,
        BomToolNames.CREATE_BOM_JOB,
        BomToolNames.GET_JOB_STATUS,
        BomToolNames.GET_JOB_RESULTS_SUMMARY);

    @Test
    void registeredToolNames_equalDeclaredConstants() {
        Set<String> registered = new TreeSet<>();
        for (Class<?> c : new Class<?>[] {
                BomFileParsingTool.class, BomMatchPipelineTool.class,
                BomAiEnhancementTool.class, BomReviewGenerationTool.class,
                BomJobCreationTool.class, BomJobStatusTool.class,
                BomJobResultsSummaryTool.class}) {
            Arrays.stream(c.getDeclaredMethods())
                .map(m -> m.getAnnotation(Tool.class))
                .filter(t -> t != null)
                .forEach(t -> {
                    assertFalse(t.name().isBlank(),
                        c.getSimpleName() + " 的 @Tool 必须显式指定 name，不能依赖方法名");
                    registered.add(t.name());
                });
        }
        assertEquals(new TreeSet<>(ALL_NAMES), registered);
    }
}
