package com.richard.fyoung.bom.pipeline;

import com.richard.fyoung.bom.domain.entity.BomJobDO;

/**
 * 步骤处理器接口。每个状态机步骤实现此接口。
 */
public interface StepHandler {

    /**
     * 执行步骤逻辑。
     * @param job 当前任务（已从数据库加载，含最新状态）
     * @return 步骤执行结果（成功/等待用户/失败）
     */
    StepResult execute(BomJobDO job);

    /**
     * 步骤开始前的清理操作（幂等保证）。
     * 删除上一次运行该步骤时产出的数据。
     */
    default void cleanupPrevious(BomJobDO job) {}
}
