package com.richard.fyoung.bom.pipeline;

import lombok.Data;

/**
 * 步骤执行结果。
 */
@Data
public class StepResult {

    /** 步骤执行结局 */
    public enum Outcome {
        /** 成功：状态机推进到 nextStatus */
        SUCCESS,
        /** 等待用户操作：状态机推进到需用户介入的状态，worker 不再自动推进 */
        WAIT_USER,
        /** 失败：记录 errorMessage，任务进入失败处理 */
        FAILED
    }

    /** 步骤执行结局 */
    private Outcome outcome;
    /** 下一个状态（SUCCESS / WAIT_USER 时有值） */
    private String nextStatus;
    /** 失败原因（FAILED 时有值） */
    private String errorMessage;

    public static StepResult success(String nextStatus) {
        StepResult r = new StepResult();
        r.setOutcome(Outcome.SUCCESS);
        r.setNextStatus(nextStatus);
        return r;
    }

    public static StepResult waitUser(String nextStatus) {
        StepResult r = new StepResult();
        r.setOutcome(Outcome.WAIT_USER);
        r.setNextStatus(nextStatus);
        return r;
    }

    public static StepResult failed(String errorMessage) {
        StepResult r = new StepResult();
        r.setOutcome(Outcome.FAILED);
        r.setErrorMessage(errorMessage);
        return r;
    }
}
