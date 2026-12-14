package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.sources.Sample;
import com.agenticsystemdesign.incidentinvestigationagent.tools.MetricSummary;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Prometheus writes NaN and infinities as sample values: they are dropped where the answer is parsed, so a window
 * holding only those reads as "no samples", never as a summary whose max is NaN (CodeRabbit review).
 */
class PrometheusSamplesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void nonFiniteSamplesAreDroppedAndAWindowOfThemHasNone() {
        var answer = JSON.readTree("""
                {"status":"success","data":{"resultType":"matrix","result":[{"metric":{},"values":[
                 [1767603600,"0.02"],[1767603615,"NaN"],[1767603630,"+Inf"],[1767603645,"-Inf"],[1767603660,"0.38"]
                ]}]}}""");
        assertThat(Prometheus.samples(answer)).containsExactly(new Sample(Instant.ofEpochSecond(1767603600), 0.02),
                new Sample(Instant.ofEpochSecond(1767603660), 0.38));

        var onlyNaN = JSON.readTree("""
                {"status":"success","data":{"resultType":"matrix","result":[{"metric":{},"values":[
                 [1767603600,"NaN"],[1767603615,"NaN"]]}]}}""");
        assertThat(Prometheus.samples(onlyNaN)).isEmpty();

        assertThat(MetricSummary.format(Double.NaN)).isEqualTo("NaN"); // never thrown from BigDecimal
    }
}
