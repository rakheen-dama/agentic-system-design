package com.agenticsystemdesign.parallelization.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.parallelization.report.TimingReport.BranchTime;
import com.agenticsystemdesign.parallelization.run.TraceEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TimingReportTest {

    private static final Instant START = Instant.parse("2026-12-20T16:00:00Z");

    @Test
    void theWaitForASlotEndsWhenTheFirstCallIsSent() {
        List<TraceEvent> trace = List.of(callThatEndedAfter(2_100, "RETRYABLE", 100),
                callThatEndedAfter(3_000, "OK", 400));

        BranchTime fees = TimingReport.of(START, Duration.ofSeconds(3), trace).branches().getFirst();

        assertThat(fees.waitingForSlotMs()).as("without the first call itself, and not up to the retry")
                .isEqualTo(2_000);
        assertThat(fees.calls()).isEqualTo(2);
        assertThat(fees.latencyMs()).as("both attempts").isEqualTo(500);
    }

    private static TraceEvent callThatEndedAfter(long ms, String outcome, long latencyMs) {
        return new TraceEvent(START.plusMillis(ms), "MODEL_CALL",
                Map.of("purpose", "fees", "outcome", outcome, "latencyMs", latencyMs));
    }
}
