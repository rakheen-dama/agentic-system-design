package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome.Status;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

/**
 * H4: observability mode. The same incident, read through the real tool runner from Prometheus and Loki (the live
 * realm) and from the fake tables (a realm of its own, same alert time, same rows), gives the same shaped results; a
 * stopped Loki answers UNAVAILABLE. The containers use compose.yaml's image tags and the module's config files.
 */
@EnabledIf("dockerAvailable")
@TestPropertySource(properties = "agent.sources.mode=observability")
class ObservabilityModeTest extends ToolTestSupport {

    @Autowired ObservabilityLoader loader;

    static final GenericContainer<?> PROMETHEUS = new GenericContainer<>("prom/prometheus:v3.17.0")
            .withCommand("--config.file=/etc/prometheus/prometheus.yml", "--storage.tsdb.path=/prometheus",
                    "--web.enable-otlp-receiver")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("observability/prometheus.yml")),
                    "/etc/prometheus/prometheus.yml")
            .withExposedPorts(9090)
            .waitingFor(Wait.forHttp("/-/ready").forStatusCode(200));
    static final GenericContainer<?> LOKI = new GenericContainer<>("grafana/loki:3.7.11")
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("observability/loki.yaml")),
                    "/etc/loki/local-config.yaml")
            .withExposedPorts(3100)
            .waitingFor(Wait.forHttp("/ready").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(90)));

    static boolean dockerAvailable() {
        return DockerClientFactory.instance().isDockerAvailable();
    }

    @DynamicPropertySource
    static void observability(DynamicPropertyRegistry registry) {
        Startables.deepStart(PROMETHEUS, LOKI).join();
        registry.add("agent.sources.prometheus-url",
                () -> "http://" + PROMETHEUS.getHost() + ":" + PROMETHEUS.getMappedPort(9090));
        registry.add("agent.sources.loki-url", () -> "http://" + LOKI.getHost() + ":" + LOKI.getMappedPort(3100));
    }

    @Test
    void theSameIncidentReadsAlikeFromPrometheusAndLoki() {
        // Prometheus and Loki refuse samples far from the wall clock: the world's clock is pinned to it.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        clock.pin(now);
        Instant alertAt = now.minus(Duration.ofMinutes(10));
        String fakeRealm = "h4-fake-" + now.toEpochMilli();
        world.startIncident("checkout-timeout", alertAt, Realm.LIVE); // pushed: T-120..T+10, nothing later
        world.startIncident("checkout-timeout", alertAt, fakeRealm);  // the same rows, read from the tables
        ToolContext observed = openInvestigation("checkout-api", alertAt, Realm.live());
        ToolContext fake = openInvestigation("checkout-api", alertAt, new Realm(fakeRealm, null));

        String metrics = """
                {"service":"checkout-api","metric":"http_error_ratio","from_min":-30,"to_min":20}""";
        assertThat(headline(call(observed, "query_metrics", metrics))).contains("changed at T-6")
                .isEqualTo(headline(call(fake, "query_metrics", metrics)));

        // 5,033 lines: past Loki's 5,000-line cap, so it pages. Then a case-insensitive filter with a level.
        String all = "{\"service\":\"checkout-api\",\"from_min\":-120,\"to_min\":20}";
        assertThat(headline(call(observed, "search_logs", all))).contains("lines in 6 groups")
                .isEqualTo(headline(call(fake, "search_logs", all)));
        String timeouts = "{\"service\":\"checkout-api\",\"level\":\"error\",\"contains\":\"TIMED OUT\"}";
        assertThat(headline(call(observed, "search_logs", timeouts))).contains("top SocketTimeoutException")
                .isEqualTo(headline(call(fake, "search_logs", timeouts)));

        // The incident goes on: two minutes later the feeder has pushed what came due, and the reads still agree.
        clock.advance(Duration.ofMinutes(2));
        loader.feed();
        String recent = "{\"service\":\"checkout-api\",\"level\":\"ERROR\",\"from_min\":9,\"to_min\":20}";
        assertThat(headline(call(observed, "search_logs", recent))).contains("T+9..T+12")
                .isEqualTo(headline(call(fake, "search_logs", recent)));

        LOKI.stop();
        ToolOutcome down = call(observed, "search_logs", "{\"service\":\"checkout-api\"}");
        assertThat(down.status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(down.content()).contains("UNAVAILABLE").doesNotContain("0 lines");
    }

    private static String headline(ToolOutcome outcome) {
        assertThat(outcome.status()).as(outcome.content()).isEqualTo(Status.OK);
        return outcome.content().lines().findFirst().orElseThrow().replaceFirst("^\"ev-\\d+\" ", "");
    }
}
