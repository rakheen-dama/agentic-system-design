package com.agenticsystemdesign.dataanalystagent.oneoff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.dataanalystagent.desk.DeskProperties;
import com.agenticsystemdesign.dataanalystagent.gateway.AgentProperties;
import com.agenticsystemdesign.dataanalystagent.gateway.Price;
import com.agenticsystemdesign.dataanalystagent.gateway.Retry;
import com.agenticsystemdesign.dataanalystagent.oneoff.QueryWriterConfig.Settings;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Claude costs money, so nobody gets it, or the local model in its place, without having asked for it. */
class QueryWriterConfigTest {

    private static final Price PRICE = new Price(0.10, 0.50, 0.01);
    private static final AgentProperties AGENT = new AgentProperties(
            new AgentProperties.ModelSettings("scripted", "scripted", 8192, PRICE), null, 0.02, 4,
            Duration.ofSeconds(1), Duration.ofSeconds(1), new Retry(1, Duration.ZERO, Duration.ZERO));

    @Test
    void claudeNeedsItsNameAndAKey() {
        assertThat(writer("haiku", "not-a-real-key")).isNotNull();
        assertThatThrownBy(() -> writer("haiku", " ")).hasMessageContaining("ANTHROPIC_API_KEY");
        assertThatThrownBy(() -> writer("opus", "not-a-real-key")).hasMessageContaining("only local and haiku");
        assertThat(settings("haiku", "not-a-real-key").toString()).doesNotContain("not-a-real-key");
        assertThat(new DeskProperties(null, "url", Map.of("all", "made-up")).toString()).doesNotContain("made-up");
    }

    private static QueryWriter writer(String model, String key) {
        return new QueryWriterConfig().queryWriter(settings(model, key), null, AGENT);
    }

    private static Settings settings(String model, String key) {
        return new Settings(model, new Settings.Haiku(key, "http://127.0.0.1:1", "claude-haiku-5-5", PRICE));
    }
}
