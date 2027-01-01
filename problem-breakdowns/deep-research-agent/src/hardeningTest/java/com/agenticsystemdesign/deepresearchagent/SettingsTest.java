package com.agenticsystemdesign.deepresearchagent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.GatewayConfig;
import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.run.Run;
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
            assertThat(settings.at("/server").toString()).isEqualTo("{\"address\":\"127.0.0.1\",\"port\":8126}");
            assertThat(settings.at("/agent/model").toString()).isEqualTo("{\"provider\":\"${AGENT_MODEL_PROVIDER:ollama}\","
                    + "\"name\":\"${OLLAMA_MODEL:qwen3.5:4b}\",\"context-window\":8192,\"wide-window\":32768,"
                    + "\"price\":{\"input\":0.1,\"output\":0.5,\"cache-read\":0.01}}");
            assertThat(settings.at("/agent/anthropic/name").asString()).isEqualTo("claude-haiku-5-5");
            assertThat(settings.at("/agent/budget-usd").asString()).isEqualTo("${AGENT_BUDGET_USD:0.05}");
            assertThat(settings.at("/agent/max-steps").asInt()).isEqualTo(400);
            assertThat(settings.at("/agent/response-timeout").asString()).isEqualTo("2m");
            assertThat(settings.at("/agent/retry/max-attempts").asInt()).isEqualTo(3);
        }
    }

    /** Also with characters in it that Spring takes for an expression or a placeholder. */
    @Test
    void aKeyOrAPasswordIsInNoSettingThatIsPrinted() {
        for (String key : new String[] {KEY, KEY + "#{", KEY + "${x}", KEY + "#{T(java.lang.Math).PI}"}) {
            gatewayContext("agent.model.provider=anthropic", "agent.ollama.base-url=http://orla:" + KEY + "@x")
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
     * Ollama's address can hold a password. Whether it is a URL shows when the app starts or at the first call, and neither
     * may quote it.
     */
    @Test
    void anAddressOfOllamaThatIsNoneIsNotPrintedAnywhere() {
        for (String broken : List.of("http://orla:%s-pass word@localhost:1", "http://orla:%s@localhost:x",
                "http://orla:%s%%zz@localhost:1", "http://orla:%s{x}@localhost:1", "http://orla:%s${x}@localhost:1",
                "http://orla:%s#{1/0}@localhost:1", "http://orla:%s[@localhost:1", "ht!tp://orla:%s@localhost:1",
                "orla:%s@localhost:1", "http://orla:%s@localhost:1", "%s")) {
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
                        Throwable failure = catchThrowable(() -> context.getBean("gateway", ModelGateway.class).complete(
                                new Run("run", 1.00, 8), new ModelRequest("test", List.of(Message.user("Who?")), 5, null)));
                        failure.printStackTrace(trace);
                    });
            assertThat(printed.toString()).as(broken).isNotBlank().doesNotContain(KEY, "orla");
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
