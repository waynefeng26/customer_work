package com.richard.fyoung.bom.pipeline;

import lombok.Data;

/**
 * 步骤执行结果。
 */
@Data
public class StepResult {

    public enum Outcome { SUCCESS, WAIT_USER, FAILED }

    private Outcome outcome;
    private String nextStatus;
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
