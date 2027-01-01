package com.agenticsystemdesign.multiagentcoordination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.agenticsystemdesign.multiagentcoordination.exam.Setup;
import com.agenticsystemdesign.multiagentcoordination.gateway.AgentProperties;
import com.agenticsystemdesign.multiagentcoordination.gateway.GatewayConfig;
import com.agenticsystemdesign.multiagentcoordination.gateway.Message;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Limits that stand in application.yaml only, and where a key could be printed. */
class SettingsTest {

    private static final String KEY = "FAKE-key-for-a-test";

    @Test
    void theAppAnswersOnThisMachineOnlyAndEverythingHasALimit() throws Exception {
        try (InputStream yaml = SettingsTest.class.getResourceAsStream("/application.yaml")) {
            JsonNode settings = YAMLMapper.builder().build().readTree(yaml);
            assertThat(settings.at("/server").toString()).isEqualTo("{\"address\":\"127.0.0.1\",\"port\":8125}");
            assertThat(settings.at("/agent/model").toString()).isEqualTo("{\"provider\":\"${AGENT_MODEL_PROVIDER:ollama}\","
                    + "\"name\":\"${OLLAMA_MODEL:qwen3.5:4b}\",\"context-window\":8192,"
                    + "\"price\":{\"input\":0.1,\"output\":0.5,\"cache-read\":0.01}}");
            assertThat(settings.at("/agent/anthropic/name").asString()).isEqualTo("claude-haiku-5-5");
            assertThat(settings.at("/agent/budget-usd").asString()).isEqualTo("${AGENT_BUDGET_USD:0.02}");
            assertThat(settings.at("/agent/max-steps").asInt()).isEqualTo(30);
            assertThat(settings.at("/agent/response-timeout").asString()).isEqualTo("60s");
            assertThat(settings.at("/agent/retry/max-attempts").asInt()).isEqualTo(3);
        }
    }

    /** Also with characters in it that Spring takes for an expression or a placeholder. */
    @Test
    void aKeyOrAPasswordIsInNoSettingThatIsPrinted() {
        for (String key : new String[] {KEY, KEY + "#{", KEY + "${x}", KEY + "#{T(java.lang.Math).PI}"}) {
            gatewayContext("agent.model.provider=anthropic", "agent.ollama.base-url=http://tamsin:" + KEY + "@x")
                    .withSystemProperties("ANTHROPIC_API_KEY=" + key)
                    .run(context -> {
                        StringWriter printed = new StringWriter();
                        if (context.getStartupFailure() != null) {
                            context.getStartupFailure().printStackTrace(new PrintWriter(printed));
                        } else {
                            AgentProperties agent = context.getBean(AgentProperties.class);
                            assertThat(agent.anthropic().apiKey()).isEqualTo(key);
                            printed.write(agent.toString());
                        }
                        assertThat(printed.toString()).doesNotContain(KEY);
                    });
        }
    }

    /**
     * Ollama's address can hold a password. Whether it is a URL shows when the app starts, at the first call or when the exam
     * looks up the model, and none of the three may quote it.
     */
    @Test
    void anAddressOfOllamaThatIsNoneIsNotPrintedAnywhere() {
        for (String broken : List.of("http://tamsin:%s-pass word@localhost:1", "http://tamsin:%s@localhost:x",
                "http://tamsin:%s%%zz@localhost:1", "http://tamsin:%s{x}@localhost:1", "http://tamsin:%s${x}@localhost:1",
                "http://tamsin:%s#{1/0}@localhost:1", "http://tamsin:%s[@localhost:1", "ht!tp://tamsin:%s@localhost:1",
                "tamsin:%s@localhost:1", "http://tamsin:%s@localhost:1", "%s")) {
            String address = broken.formatted(KEY);
            StringWriter printed = new StringWriter();
            PrintWriter trace = new PrintWriter(printed);
            gatewayContext("agent.model.provider=ollama", "agent.connect-timeout=1s", "agent.retry.max-attempts=1")
                    .withSystemProperties("OLLAMA_BASE_URL=" + address)
                    .run(context -> {
                        if (context.getStartupFailure() != null) {
                            context.getStartupFailure().printStackTrace(trace);
                            return;
                        }
                        Throwable failure = catchThrowable(() -> context.getBean(ModelGateway.class).complete(
                                new Run("run", 1.00, 8), new ModelRequest("test", List.of(Message.user("Who?")), 5, null)));
                        failure.printStackTrace(trace);
                    });
            Throwable lookedUp = catchThrowable(() -> Setup.localModel(address, "qwen3.5:4b"));
            lookedUp.printStackTrace(trace);
            assertThat(printed.toString()).as(broken).contains("no answer from Ollama, so nothing is measured")
                    .doesNotContain(KEY, "tamsin");
        }
    }

    private static ApplicationContextRunner gatewayContext(String... settings) {
        return new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(GatewayConfig.class)
                .withBean(RestClient.Builder.class, RestClient::builder)
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .withPropertyValues(settings);
    }
}
