package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * The stop conditions of one run, frozen at intake. Deadlines count active time only: time spent waiting for a
 * maintainer doesn't use them up.
 *
 * @param maxTurns            model turns the loop may take
 * @param softDeadlineSeconds active time after which the harness asks the model to wrap up
 * @param hardDeadlineSeconds active time after which the harness cancels the in-flight call and stops the run
 * @param budgetUsd           spend cap for the run, subagents and failed attempts included
 * @param repeatNudgeAt       the same tool + arguments + result this many times: a note asks the model to change course
 * @param repeatStopAt        ...this many times: the run stops
 * @param repairLimit         failed tool calls in a row (garbled, unknown, refused) before the run stops as INCOMPLETE
 * @param replyTokens         output tokens each model call reserves (its {@code max_tokens})
 */
public record Limits(int maxTurns, int softDeadlineSeconds, int hardDeadlineSeconds, double budgetUsd,
                     int repeatNudgeAt, int repeatStopAt, int repairLimit, int replyTokens) {
}
