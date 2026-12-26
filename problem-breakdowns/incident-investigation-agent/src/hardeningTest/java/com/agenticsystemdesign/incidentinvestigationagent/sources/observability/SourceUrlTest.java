package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** What a source's error says is logged, and told to the model as the reason why there is no data. */
class SourceUrlTest {

    @Test
    void aPasswordInASourcesUrlIsNotInItsError() {
        String url = "http://maya:s3cret@127.0.0.1:1";
        Duration second = Duration.ofSeconds(1);
        AgentProperties props = mock(AgentProperties.class);
        when(props.sources()).thenReturn(new AgentProperties.Sources("observability", url, url, second, second));
        Prometheus prometheus = new ObservabilityConfig().prometheus(props, RestClient.builder(), JsonMapper.shared());

        Throwable refused = catchThrowable(() -> prometheus.samples("m", "j", "r", Instant.EPOCH, Instant.EPOCH));

        assertThat(refused.toString()).contains("127.0.0.1:1").doesNotContain("maya", "s3cret");
    }
}
