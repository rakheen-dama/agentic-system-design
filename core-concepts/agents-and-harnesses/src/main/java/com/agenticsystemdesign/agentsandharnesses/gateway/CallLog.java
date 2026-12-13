package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every try of every model call: one {@code llm.calls} log line and one trace row, failed tries included at the
 * worst case they were charged.
 *
 * <p>Guarantee: what the gateway charged is in the trace before the gateway moves on, a cancelled try included (the
 * write is made with the thread's interrupt set aside, so the cancellation that stopped the try can't stop its row).
 * The trace is the run's metered spend. Rows carry counts and a short reason, never prompt text.
 */
class CallLog {

    /** The try returned a reply. */
    static final String OK = "ok";
    /** The try failed at no cost and the gateway tried again in-process. */
    static final String RETRIED = "retried";
    /** The try failed and the attempt ended with it (failed or cancelled, or the money ran out). */
    static final String FAILED = "failed";

    private static final Logger log = LoggerFactory.getLogger("llm.calls");
    private static final int DETAIL_CHARS = 200;

    private final Trace trace;

    CallLog(Trace trace) {
        this.trace = trace;
    }

    /** One try: {@code tryNumber} of {@code triesAllowed} within the workflow's attempt {@code attempt}. */
    void record(String runId, String model, int seq, int attempt, int tryNumber, int triesAllowed, String status,
                Usage usage, double costUsd, double worstCaseUsd, String reason) {
        String detail = "try " + tryNumber + "/" + triesAllowed + (reason == null ? "" : ": " + shorten(reason));
        boolean interrupted = Thread.interrupted(); // a cancelled try: the pool or the driver would give up on it
        try {
            trace.record(new TraceEvent(runId, TraceEvent.Kind.MODEL_CALL, model, seq, attempt, status, usage,
                    costUsd, detail));
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        log.info("run={} seq={} attempt={} try={}/{} model={} status={} in={} cached={} cacheWrite={} est={} out={} "
                        + "cost=${} worst=${} latency={}ms{}", runId, seq, attempt, tryNumber, triesAllowed, model,
                status, usage.inputTokens(), usage.cachedInputTokens(), usage.cacheWriteTokens(),
                usage.estimatedInputTokens(), usage.outputTokens(),
                dollars(costUsd), dollars(worstCaseUsd), usage.latencyMs(),
                reason == null ? "" : " reason=" + shorten(reason));
    }

    private static String dollars(double usd) {
        return String.format(Locale.ROOT, "%.6f", usd);
    }

    private static String shorten(String text) {
        String oneLine = text.replaceAll("\\s+", " ").strip();
        return oneLine.length() <= DETAIL_CHARS ? oneLine : oneLine.substring(0, DETAIL_CHARS) + "...";
    }
}
