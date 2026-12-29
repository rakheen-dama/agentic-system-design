package com.agenticsystemdesign.codeexecution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.codeexecution.gateway.AgentProperties;
import com.agenticsystemdesign.codeexecution.exam.LocalModel;
import com.agenticsystemdesign.codeexecution.gateway.GatewayConfig;
import com.agenticsystemdesign.codeexecution.gateway.Message;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.gateway.ModelRequest;
import com.agenticsystemdesign.codeexecution.run.LimitException;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.run.Runs;
import com.agenticsystemdesign.codeexecution.shop.Customer;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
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
            assertThat(settings.at("/server").toString()).isEqualTo("{\"address\":\"127.0.0.1\",\"port\":8124}");
            assertThat(settings.at("/sandbox").toString())
                    .isEqualTo("{\"docker\":\"docker\",\"order-limit\":\"20s\",\"time-limit\":\"10s\"}");
            assertThat(settings.at("/agent/model").toString()).isEqualTo("{\"provider\":\"${AGENT_MODEL_PROVIDER:ollama}\","
                    + "\"name\":\"${OLLAMA_MODEL:qwen3.5:4b}\",\"context-window\":8192,\"wide-window\":32768,"
                    + "\"price\":{\"input\":0.1,\"output\":0.5,\"cache-read\":0.01}}");
            assertThat(settings.at("/agent/budget-usd").asString()).isEqualTo("${AGENT_BUDGET_USD:0.02}");
            assertThat(settings.at("/agent/max-steps").asInt()).isEqualTo(8);
            assertThat(settings.at("/agent/retry/max-attempts").asInt()).isEqualTo(3);
        }
    }

    /** Also with characters in it that Spring takes for an expression or a placeholder. */
    @Test
    void aKeyOrAPasswordIsInNoSettingThatIsPrinted() {
        for (String key : new String[] {KEY, KEY + "#{", KEY + "${x}", KEY + "#{T(java.lang.Math).PI}"}) {
            gatewayContext("agent.model.provider=anthropic", "agent.ollama.base-url=http://ines:" + KEY + "@x")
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

    /** Asked with a text that fits no window, so nothing is sent: the refusal names the window that the gateway has. */
    @Test
    void claudeHasAWiderWindowForThePlainVersion() {
        ModelRequest tooLong = new ModelRequest("test", List.of(Message.user("x".repeat(500_000))), List.of(), 5, false, null, 0.0);
        for (Map.Entry<String, String> provider : Map.of("ollama", "8192 32768 0.02", "anthropic", "8192 100000 0.05").entrySet()) {
            gatewayContext("agent.model.provider=" + provider.getKey()).withSystemProperties("ANTHROPIC_API_KEY=" + KEY).run(context -> {
                Run run = context.getBean(Runs.class).start();
                StringBuilder limits = new StringBuilder();
                for (String gateway : List.of("gateway", "wideGateway")) {
                    String refusal = catchThrowableOfType(LimitException.class,
                            () -> context.getBean(gateway, ModelGateway.class).complete(run, tooLong)).getMessage();
                    limits.append(refusal.substring(refusal.lastIndexOf(' ') + 1)).append(' ');
                }
                assertThat(limits.append(run.totals().budgetUsd()).toString()).as(provider.getKey()).isEqualTo(provider.getValue());
            });
        }
    }

    private static ApplicationContextRunner gatewayContext(String... settings) {
        return new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(GatewayConfig.class)
                .withBean(RestClient.Builder.class, RestClient::builder)
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .withPropertyValues(settings);
    }

    /**
     * Ollama's address can hold a password. Whether it is a URL shows when the app starts, at the first call or when the exam
     * looks up the model, and none of the three may quote it.
     */
    @Test
    void anAddressOfOllamaThatIsNoneIsNotPrintedAnywhere() {
        for (String broken : List.of("http://ines:%s-pass word@localhost:1", "http://ines:%s@localhost:x",
                "http://ines:%s%%zz@localhost:1",
                "http://ines:%s{x}@localhost:1", "http://ines:%s${x}@localhost:1", "http://ines:%s#{1/0}@localhost:1",
                "http://ines:%s[@localhost:1", "ht!tp://ines:%s@localhost:1", "ines:%s@localhost:1",
                "http://ines:%s@localhost:1", "%s")) {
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
                        try {
                            context.getBean("gateway", ModelGateway.class).complete(new Run("run", 1.00, 8), new ModelRequest("test",
                                    List.of(Message.user("Who?")), List.of(), 5, false, null, 0.0));
                        } catch (RuntimeException e) {
                            e.printStackTrace(trace);
                        }
                    });
            try {
                LocalModel.describe(address, "qwen3.5:4b");
            } catch (RuntimeException e) {
                e.printStackTrace(trace);
            }
            assertThat(printed.toString()).as(broken).contains("no answer from Ollama: is it running").doesNotContain(KEY, "ines");
        }
    }

    /** What is filmed is what was measured. C-214 is in the prompts' examples, so nobody may have that number. */
    @Test
    void theMonthIsTheMeasuredOne() {
        assertThat(Shop.VAN.all()).hasSize(400);
        assertThat(Shop.VAN.all().stream().filter(d -> d.round().equals("B") && d.late() && d.minutesLate() > 40)
                .map(d -> String.valueOf(d.id()))).containsExactlyElementsOf(Shop.OVER_FORTY);
        assertThat(Shop.VAN.all().stream().filter(d -> d.minutesLate() == null)).hasSize(7).noneMatch(d -> d.late());
        assertThat(Shop.BOOK.all()).hasSize(100).extracting(Customer::id).doesNotHaveDuplicates().doesNotContain("C-214");
    }
}
