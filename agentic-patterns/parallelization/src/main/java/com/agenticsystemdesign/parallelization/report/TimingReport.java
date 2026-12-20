package com.agenticsystemdesign.parallelization.report;

import com.agenticsystemdesign.parallelization.run.TraceEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where the time of a fan-out went, from the run's trace. A branch waits in two places: here, for a slot, and then at
 * the model, behind the other calls. More slots move the queue from the first place to the second. They make it shorter
 * only if the model really serves calls side by side.
 *
 * @param wallMs       start to finish, for all branches together
 * @param outputTokens of all branches: compare two wall times only with this next to them
 */
public record TimingReport(long wallMs, int outputTokens, List<BranchTime> branches) {

    /**
     * One branch's calls, retries included.
     *
     * @param waitingForSlotMs     from the start of the fan-out until the branch's first call was sent
     * @param modelMs              the model's own work; null if it wasn't reported, as for a call that never finished
     * @param waitingAndOverheadMs the rest of the latency, mostly the queue at the model; null if modelMs is
     */
    public record BranchTime(String branch, int calls, long waitingForSlotMs, long latencyMs, Long modelMs,
                             Long waitingAndOverheadMs, int outputTokens) { }

    public static TimingReport of(Instant started, Duration wall, List<TraceEvent> trace) {
        Map<String, List<TraceEvent>> sent = new LinkedHashMap<>();
        for (TraceEvent event : trace) {
            if (event.kind().equals("MODEL_CALL") && !"REFUSED".equals(event.data().get("outcome"))) {
                sent.computeIfAbsent((String) event.data().get("purpose"), _ -> new ArrayList<>()).add(event);
            }
        }
        List<BranchTime> branches = sent.entrySet().stream().map(e -> time(e.getKey(), started, e.getValue()))
                .toList();
        return new TimingReport(wall.toMillis(), branches.stream().mapToInt(BranchTime::outputTokens).sum(), branches);
    }

    private static BranchTime time(String branch, Instant started, List<TraceEvent> events) {
        List<Map<String, Object>> calls = events.stream().map(TraceEvent::data).toList();
        // An event is written when its call ends.
        Instant firstSent = events.getFirst().at().minusMillis(number(calls.getFirst(), "latencyMs", 0));
        long latencyMs = sum(calls, "latencyMs");
        boolean known = calls.stream().allMatch(call -> number(call, "modelMs", -1) >= 0);
        Long modelMs = known ? sum(calls, "modelMs") : null;
        return new BranchTime(branch, calls.size(), Math.max(0, Duration.between(started, firstSent).toMillis()),
                latencyMs, modelMs, known ? latencyMs - modelMs : null, (int) sum(calls, "outputTokens"));
    }

    private static long sum(List<Map<String, Object>> calls, String key) {
        return calls.stream().mapToLong(call -> number(call, key, 0)).sum();
    }

    private static long number(Map<String, Object> call, String key, long ifMissing) {
        return call.get(key) instanceof Number n ? n.longValue() : ifMissing;
    }
}
