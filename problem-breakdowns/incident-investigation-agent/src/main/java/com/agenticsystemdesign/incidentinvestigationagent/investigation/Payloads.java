package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import java.time.Instant;
import java.util.List;

/**
 * The records the investigation workflows and their activities exchange (Temporal payloads: strings, numbers,
 * lists, instants and enums only).
 */
public final class Payloads {

    private Payloads() { }

    /**
     * What the workflow needs to run, read once by {@code prepare}: a config change reaches the next investigation,
     * never one mid-run.
     *
     * @param asOf    a replay's fixed clock, or null (live)
     * @param version the profile and flags frozen at intake (e.g. {@code mixed+verifier})
     */
    public record Preparation(String investigationId, String service, String realm, Instant asOf, Instant alertAt,
                              String version, boolean verifier, String slackChannel, RunLimits limits) { }

    /** {@code agent.limits.*} as of {@code prepare}. */
    public record RunLimits(long softTimeMillis, long hardTimeMillis, double softBudgetFraction, int maxLeadSteps,
                            int maxSubSteps, int repairLimit, int maxLeadsPerRound, int maxRounds,
                            int maxVerifyRounds) { }

    /**
     * One model call of one author's loop.
     *
     * @param notes harness notes for this call only (a limit is near, a lead came back)
     */
    public record StepRequest(String investigationId, String author, AuthorKind authorKind, int step,
                              List<String> notes) {

        public StepRequest {
            notes = notes == null ? List.of() : List.copyOf(notes);
        }
    }

    /** What one model call decided: text, tool calls, or why it stopped. */
    public record StepDecision(String text, List<ToolCall> calls, Stop stop, String error) {

        public StepDecision {
            calls = calls == null ? List.of() : List.copyOf(calls);
        }
    }

    public enum Stop {
        OK,
        /** The provider couldn't parse the model's tool call: the model is told, it counts toward the repair limit. */
        MALFORMED,
        /** Neither text nor a tool call. */
        EMPTY,
        /** The budget row refused the call (money, model calls, or closed). */
        BUDGET,
        /** The context didn't fit the window even after compaction. */
        CONTEXT,
        /** The provider kept failing. */
        MODEL_DOWN
    }

    /** The lead's {@code conclude}: a structured cause and the evidence it rests on. */
    public record ProposalDraft(String investigationId, String author, CauseKind causeKind, String service,
                                String changeId, String statement, List<Integer> evidenceSeqs,
                                List<String> unresolved) { }

    /** One lead handed to a subagent (child workflow {@code <inv>-r<round>-l<n>}). */
    public record LeadAssignment(String investigationId, int round, int leadNo, String question, String service) {

        public String author() {
            return investigationId + "-r" + round + "-l" + leadNo;
        }
    }

    /**
     * What a subagent returns: a statement, a status and evidence ids, never its transcript.
     *
     * @param status ESTABLISHED | RULED_OUT | UNRESOLVED
     */
    public record LeadResult(int leadNo, String status, String statement, List<Integer> evidenceSeqs) { }

    /** How an investigation ended. */
    public record Outcome(InvestigationStatus status, String label) { }
}
