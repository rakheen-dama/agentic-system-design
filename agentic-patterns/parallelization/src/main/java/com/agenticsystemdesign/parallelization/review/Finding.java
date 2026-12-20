package com.agenticsystemdesign.parallelization.review;

/** @param problem one sentence, in the model's words */
public record Finding(String clause, String problem, Severity severity) {

    public enum Severity { HIGH, MEDIUM, LOW }
}
