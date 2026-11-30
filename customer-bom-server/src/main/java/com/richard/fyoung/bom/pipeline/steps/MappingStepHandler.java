package com.richard.fyoung.bom.pipeline.steps;

import com.richard.fyoung.bom.domain.entity.BomJobDO;
import com.richard.fyoung.bom.pipeline.StepHandler;
import com.richard.fyoung.bom.pipeline.StepResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * MAPPING 步骤：列映射处理。
 * <p>P1 MVP：只处理模板匹配结果，直接进入 MAPPING_PENDING 等待用户确认。
 * P2 扩展：无模板时调用 LLM 推断。</p>
 */
@Slf4j
@Component("mappingStepHandler")
public class MappingStepHandler implements StepHandler {

    @Override
    public StepResult execute(BomJobDO job) {
        log.info("job {} mapping step: columnMapping={}", job.getJobUuid(),
            job.getColumnMapping() != null ? "pre-filled" : "empty");
        return StepResult.waitUser("MAPPING_PENDING");
    }
}
