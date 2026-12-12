package com.agenticsystemdesign.llmfundamentals.agent;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Where one request spent its time, stage by stage, so "the agent is slow" becomes "prefill took 2 s because
 * we sent the whole handbook". Model time is split the way the lesson splits it: prefill (reading the prompt),
 * time to the first answer token (what the customer waits for), decode (writing the rest).
 */
public final class RequestTrace {

    private final long start = System.nanoTime();
    private final Map<String, Long> stagesMs = new LinkedHashMap<>();

    public <T> T time(String stage, Supplier<T> work) {
        long t0 = System.nanoTime();
        try {
            return work.get();
        } finally {
            stagesMs.merge(stage, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0), Long::sum);
        }
    }

    public void time(String stage, Runnable work) {
        time(stage, () -> {
            work.run();
            return null;
        });
    }

    /**
     * @param stagesMs          wall time per stage, in request-path order
     * @param modelCalls        calls made for this request (decision attempts plus any summary)
     * @param prefillMs         summed over the calls
     * @param firstAnswerTokenMs from the start of the decision call to its first answer token
     * @param decodeMs          summed over the calls
     */
    public record Summary(Map<String, Long> stagesMs, int modelCalls, long prefillMs, long firstAnswerTokenMs,
                          long decodeMs, long totalMs, int inputTokens, int outputTokens, int reasoningTokens,
                          int cachedInputTokens, double costUsd) { }

    public Summary summarise(List<ModelResponse> calls, ModelResponse decisionCall) {
        long prefill = calls.stream().mapToLong(r -> Math.max(0, r.timings().prefillMs())).sum();
        long decode = calls.stream().mapToLong(r -> Math.max(0, r.timings().decodeMs())).sum();
        return new Summary(new LinkedHashMap<>(stagesMs), calls.size(),
                prefill, decisionCall == null ? -1 : decisionCall.timings().firstContentMs(), decode,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                calls.stream().mapToInt(r -> r.usage().inputTokens()).sum(),
                calls.stream().mapToInt(r -> r.usage().outputTokens()).sum(),
                calls.stream().mapToInt(r -> r.usage().reasoningTokens()).sum(),
                calls.stream().mapToInt(r -> r.usage().cachedInputTokens()).sum(),
                calls.stream().mapToDouble(ModelResponse::costUsd).sum());
    }
}
