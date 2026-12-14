package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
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

    /** {@code agent.limits.*} and {@code agent.notifications.*} as of {@code prepare}. */
    public record RunLimits(long softTimeMillis, long hardTimeMillis, double softBudgetFraction, int maxLeadSteps,
                            int maxSubSteps, int repairLimit, int maxLeadsPerRound, int maxRounds,
                            int maxVerifyRounds, long updateIntervalMillis, long heartbeatMillis) { }

    /**
     * One model call of one author's loop ({@code callKey} = {@code <author>/step-<step>}).
     *
     * @param notes harness notes, saved as turns before the call (a limit is near, a verdict came back)
     */
    public record StepRequest(String investigationId, String author, AuthorKind authorKind, int step,
                              List<String> notes) {

        public StepRequest {
            notes = notes == null ? List.of() : List.copyOf(notes);
        }

        public String callKey() {
            return author + "/step-" + step;
        }
    }

    /**
     * What one model call decided: text, tool calls, or why it stopped.
     *
     * @param budgetUsed spent plus reserved as a share of the cap, after the call (the soft limit reads it)
     */
    public record StepDecision(String text, List<ToolCall> calls, Stop stop, String error, double budgetUsed) {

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
        /** The budget row refused the call (money, model calls, or closed): the hard limit. */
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

    /** A control tool's result for the model, and the row it saved ({@code seq} 0 when the call was INVALID). */
    public record Recorded(ToolOutcome outcome, int seq) {

        public boolean saved() {
            return seq > 0;
        }
    }

    /** {@code delegate_leads}: the leads assigned, or a refusal for the model. */
    public record Delegation(List<LeadAssignment> leads, ToolOutcome refusal) {

        public Delegation {
            leads = leads == null ? List.of() : List.copyOf(leads);
        }
    }

    /**
     * One lead handed to a subagent (child workflow {@code <inv>-r<round>-l<n>}).
     *
     * @param evidenceSeqs the evidence the lead passed along with the question
     * @param realm        the realm its tools read (with {@code asOf} for a replay)
     * @param limits       the investigation's limits (the subagent's steps and repairs)
     */
    public record LeadAssignment(String investigationId, int round, int leadNo, String question, String service,
                                 List<Integer> evidenceSeqs, String realm, Instant asOf, Instant alertAt,
                                 RunLimits limits) {

        public LeadAssignment {
            evidenceSeqs = evidenceSeqs == null ? List.of() : List.copyOf(evidenceSeqs);
        }

        public String author() {
            return investigationId + "-r" + round + "-l" + leadNo;
        }
    }

    /**
     * What a subagent returns: a statement, a status and evidence ids, never its transcript.
     *
     * @param status ESTABLISHED | RULED_OUT | UNRESOLVED
     */
    public record LeadResult(int leadNo, String status, String statement, List<Integer> evidenceSeqs) {

        public LeadResult {
            evidenceSeqs = evidenceSeqs == null ? List.of() : List.copyOf(evidenceSeqs);
        }
    }

    /** {@code report_lead}: the result for the model, and the lead's result once it is valid (else null). */
    public record LeadReport(ToolOutcome outcome, LeadResult result) { }

    /** How an investigation ended. */
    public record Outcome(InvestigationStatus status, String label) { }
}
