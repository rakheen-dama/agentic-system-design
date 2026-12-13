package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every try of every model call: one {@code llm.calls} log line and one trace row, failed tries included at the
 * worst case they were charged.
 *
 * <p>Guarantee: what the gateway charged is in the trace before the gateway moves on, so a later activity attempt,
 * in any process, reads back what earlier attempts of the same seq cost. Rows carry counts and a short reason, never
 * prompt text.
 */
class CallLog {

    /** The try returned a reply. */
    static final String OK = "ok";
    /** The try failed at no cost and the gateway tried again in-process: the attempt was still running. */
    static final String RETRIED = "retried";
    /** The try failed and the attempt ended with it (thrown to Temporal, or the money ran out). */
    static final String FAILED = "failed";

    private static final Logger log = LoggerFactory.getLogger("llm.calls");
    private static final int DETAIL_CHARS = 200;

    private final Trace trace;

    CallLog(Trace trace) {
        this.trace = trace;
    }

    /** This seq's model-call rows, every attempt, in the order they were recorded. */
    List<TraceEvent> calls(String runId, int seq) {
        return trace.events(runId).stream()
                .filter(e -> e.kind() == TraceEvent.Kind.MODEL_CALL && e.seq() == seq)
                .toList();
    }

    /** One try: {@code tryNumber} of {@code triesAllowed} within activity attempt {@code attempt}. */
    void record(String runId, String model, int seq, int attempt, int tryNumber, int triesAllowed, String status,
                Usage usage, double costUsd, double worstCaseUsd, String reason) {
        String detail = "try " + tryNumber + "/" + triesAllowed + (reason == null ? "" : ": " + shorten(reason));
        trace.record(new TraceEvent(runId, TraceEvent.Kind.MODEL_CALL, model, seq, attempt, status, usage, costUsd,
                detail));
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
