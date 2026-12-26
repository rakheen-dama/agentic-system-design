package com.agenticsystemdesign.memory;

import static org.assertj.core.api.Assertions.assertThat;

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
            assertThat(settings.at("/agent/budget-usd").asString()).isEqualTo("${AGENT_BUDGET_USD:0.02}");
            assertThat(settings.at("/agent/max-steps").asInt()).isEqualTo(120);
            assertThat(settings.at("/agent/model/context-window").asInt()).isEqualTo(8192);
        }
    }
}
