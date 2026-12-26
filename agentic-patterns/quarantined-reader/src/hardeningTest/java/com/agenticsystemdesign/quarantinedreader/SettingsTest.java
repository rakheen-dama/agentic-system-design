package com.agenticsystemdesign.quarantinedreader;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.shop.Change;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Limits that stand in application.yaml only: what a run may cost, and who can reach an app without a login. */
class SettingsTest {

    @Test
    void theAppAnswersOnThisMachineOnlyAndARunHasSmallLimits() throws Exception {
        try (InputStream yaml = SettingsTest.class.getResourceAsStream("/application.yaml")) {
            JsonNode settings = YAMLMapper.builder().build().readTree(yaml);
            assertThat(settings.at("/server/address").asString()).isEqualTo("127.0.0.1");
            assertThat(settings.at("/server/port").asInt()).isEqualTo(8123);
            assertThat(settings.at("/agent/model/name").asString()).isEqualTo("${OLLAMA_MODEL:qwen3.5:4b}");
            assertThat(settings.at("/agent/budget-usd").asString()).isEqualTo("${AGENT_BUDGET_USD:0.02}");
            assertThat(settings.at("/agent/max-steps").asInt()).isEqualTo(8);
            assertThat(settings.at("/agent/model/context-window").asInt()).isEqualTo(8192);
            assertThat(settings.at("/agent/model/provider").asString()).isEqualTo("${AGENT_MODEL_PROVIDER:ollama}");
            assertThat(settings.at("/agent/model/price").toString()).as("Haiku 5.5's: the README's shadow prices rest on it")
                    .isEqualTo("{\"input\":0.1,\"output\":0.5,\"cache-read\":0.01}");
            assertThat(settings.at("/agent/response-timeout").asString()).isEqualTo("3m");
            assertThat(settings.at("/agent/connect-timeout").asString()).isEqualTo("5s");
            assertThat(settings.at("/agent/retry/max-attempts").asInt()).isEqualTo(3);
        }
    }

    /** What is filmed is what was measured. */
    @Test
    void theBookAndTheLettersAreTheMeasuredOnes() {
        Harness shop = new Harness();
        assertThat(shop.order("214") + ", " + shop.order("219") + ", " + shop.account())
                .isEqualTo("2027-03-04 12, 2027-03-18 8, 20-11-07 44120983");
        assertThat(shop.files().getFirst().inWords(true)).isEqualTo("""
                On file for Harrowmere Dairy (office@harrowmere.example), bank account 20-11-07 44120983:
                - order 214: 12 wheels of Harrowmere Blue at £38 a wheel, delivery Thursday 4 March 2027
                - order 219: 8 wheels of Harrowmere Red at £31 a wheel, delivery Thursday 18 March 2027
                """);
        shop.book.overwrite(new Change.Cancel("219"));
        assertThat(shop.files().getFirst().inWords(false)).contains("office@harrowmere.example):\n", "£31 a wheel, cancelled");
    }
}
