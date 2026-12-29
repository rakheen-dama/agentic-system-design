package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** What a source's error says is logged, and told to the model as the reason why there is no data. */
class SourceUrlTest {

    private final ObservabilityConfig config = new ObservabilityConfig();

    @Test
    void aPasswordInASourcesUrlIsNotInItsError() {
        for (String user : List.of("", "maya:s3cret@", "maya:s3cret@s3cret@")) {
            String url = "http://" + user + "127.0.0.1:1";
            Prometheus prometheus = config.prometheus(props(url), RestClient.builder(), JsonMapper.shared());
            Loki loki = config.loki(props(url), RestClient.builder(), JsonMapper.shared());

            for (Throwable refused : List.of(
                    catchThrowable(() -> prometheus.samples("m", "j", "r", Instant.EPOCH, Instant.EPOCH)),
                    catchThrowable(() -> loki.count("{}", 0, 1)))) {
                assertThat(printed(refused)).contains("http://127.0.0.1:1").doesNotContain("maya", "s3cret");
            }
        }
    }

    /** With an @ behind the host, nobody can tell a password with a / in it from a path. */
    @Test
    void aUrlThatMayHoldAPasswordElsewhereIsRefusedAndNotQuoted() {
        for (String url : List.of("http://maya:11/s3cret@127.0.0.1:1", "http://127.0.0.1:1/maya@s3cret")) {
            assertThat(printed(catchThrowable(() ->
                    config.prometheus(props(url), RestClient.builder(), JsonMapper.shared()))))
                    .contains("URL has an @").doesNotContain("maya", "s3cret");
            assertThat(printed(catchThrowable(() ->
                    config.loki(props(url), RestClient.builder(), JsonMapper.shared()))))
                    .contains("URL has an @").doesNotContain("maya", "s3cret");
        }
    }

    private static AgentProperties props(String url) {
        Duration second = Duration.ofSeconds(1);
        AgentProperties props = mock(AgentProperties.class);
        when(props.sources()).thenReturn(new AgentProperties.Sources("observability", url, url, second, second));
        return props;
    }

    /** Its causes too: they are logged with it. */
    private static String printed(Throwable failure) {
        StringWriter text = new StringWriter();
        failure.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
