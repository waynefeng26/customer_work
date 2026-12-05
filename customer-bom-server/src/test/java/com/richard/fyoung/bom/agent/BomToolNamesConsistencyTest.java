package com.richard.fyoung.bom.agent;

import com.richard.fyoung.bom.agent.tools.BomAiEnhancementTool;
import com.richard.fyoung.bom.agent.tools.BomFileParsingTool;
import com.richard.fyoung.bom.agent.tools.BomMatchPipelineTool;
import com.richard.fyoung.bom.agent.tools.BomReviewGenerationTool;
import io.agentscope.core.tool.Tool;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 守住"同一个工具名在三处必须一致"：{@code @Tool(name)}（模型实际看到的名字）、
 * SOP 文本（模型被要求调用的名字）、{@link BomToolNames}（FlowGuard 校验用的名字）。
 *
 * <p>历史问题：{@code @Tool} 未写 name 时取 Java 方法名（parseBomFile），
 * 而 SOP 写的是 parse_bom_file，模型按 SOP 会调用不存在的工具。</p>
 */
class BomToolNamesConsistencyTest {

    private static final Set<String> ALL_NAMES = Set.of(
        BomToolNames.PARSE_BOM_FILE,
        BomToolNames.RUN_DETERMINISTIC_MATCH,
        BomToolNames.RUN_AI_ENHANCEMENT,
        BomToolNames.GENERATE_REVIEW_WORKBOOK);

    @Test
    void registeredToolNames_equalDeclaredConstants() {
        Set<String> registered = new TreeSet<>();
        for (Class<?> c : new Class<?>[] {
                BomFileParsingTool.class, BomMatchPipelineTool.class,
                BomAiEnhancementTool.class, BomReviewGenerationTool.class}) {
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

    @Test
    void sop_referencesEveryRegisteredToolName() {
        for (String name : ALL_NAMES) {
            assertTrue(BomSopPrompt.SOP.contains("`" + name + "`"),
                "SOP 应以 `" + name + "` 引用该工具，且与 @Tool(name) 一致");
        }
    }
}
