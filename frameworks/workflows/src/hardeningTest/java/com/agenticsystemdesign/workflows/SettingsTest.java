package com.agenticsystemdesign.workflows;

import static com.agenticsystemdesign.workflows.Meters.meter;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.workflows.metered.AgentProperties;
import com.agenticsystemdesign.workflows.metered.ModelConfig;
import com.agenticsystemdesign.workflows.metered.Runs;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.model.chat.ChatModel;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Limits that stand in application.yaml only, and where a password could be printed. */
class SettingsTest {

    private static final String PASSWORD = "FAKE-password";

    @EnableConfigurationProperties(AgentProperties.class)
    static class Bindings { }

    @Test
    void theAppAnswersOnThisMachineOnlyAndEveryRunHasALimit() throws Exception {
        try (var yaml = SettingsTest.class.getResourceAsStream("/application.yaml")) {
            JsonNode settings = YAMLMapper.builder().build().readTree(yaml);
            assertThat(settings.at("/server").toString()).isEqualTo("{\"address\":\"127.0.0.1\",\"port\":8137}");
            assertThat(settings.at("/agent").toString()).isEqualTo("{\"model\":"
                    + "{\"name\":\"${OLLAMA_MODEL:qwen3.5:4b}\","
                    + "\"context-window\":8192,\"price\":{\"input\":0.1,\"output\":0.5}},"
                    + "\"ollama.base-url\":\"${OLLAMA_BASE_URL:http://localhost:11434}\","
                    + "\"run\":{\"budget-usd\":\"${AGENT_BUDGET_USD:0.02}\",\"max-calls\":20,\"max-time\":\"3m\"}}");
            assertThat(settings.path("logging.level").toString()).isEqualTo("{\"dev.langchain4j\":\"warn\"}");
        }
    }

    /** What the app's own client sends, and that it sends it once: only the meter may try again. */
    @Test
    void theClientSendsOurSettingsAndNeverTriesAgainItself() throws Exception {
        try (ModelServer server = new ModelServer(request -> ModelServer.says("{\"candidates\": []}"))) {
            context("OLLAMA_BASE_URL=" + server.url()).run(context -> RouteGraph.run(
                    meter(context.getBean(ChatModel.class), context.getBean(Runs.class).start()), "Cancel it.", null));
            assertThat(server.received).hasSize(1);
            JsonNode sent = JsonMapper.shared().readTree(server.received.getFirst());
            assertThat(sent.path("model").asString()).isEqualTo("qwen3.5:4b");
            assertThat(sent.path("think").asBoolean(true)).isFalse();
            assertThat(sent.at("/options/num_ctx").asInt()).isEqualTo(8192);
            assertThat(sent.at("/options/num_predict").asInt()).isEqualTo(100);
            assertThat(sent.at("/options/temperature").asDouble(-1)).isZero();
            assertThat(sent.at("/format/properties/candidates").isMissingNode()).isFalse();
        }
        try (ModelServer server = new ModelServer(request -> ModelServer.fails(500, "x"))) {
            context("OLLAMA_BASE_URL=" + server.url()).run(context -> RouteGraph.run(
                    meter(context.getBean(ChatModel.class), context.getBean(Runs.class).start()), "Cancel it.", null));
            assertThat(server.received).as("the meter's three attempts").hasSize(3);
        }
    }

    /** Its own timeout is the run's whole time: a shorter one would end calls that the meter still waits for. */
    @Test
    void theClientWaitsAsLongAsARunMayTake() throws Exception {
        try (ModelServer server = new ModelServer(request -> {
            try {
                Thread.sleep(1_500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ModelServer.says("x");
        })) {
            String address = "OLLAMA_BASE_URL=" + server.url();
            context(address).run(context ->
                    assertThat(context.getBean(ChatModel.class).chat("x")).isEqualTo("x"));
            context(address, "agent.run.max-time=1s").run(context ->
                    assertThatThrownBy(() -> context.getBean(ChatModel.class).chat("x"))
                            .isInstanceOf(TimeoutException.class));
        }
    }

    /** Also one that holds what Spring takes for a placeholder or an expression, or that makes no URL at all. */
    @Test
    void anAddressWithAPasswordIsNotPrintedAnywhere() {
        for (String broken : List.of("http://ines:%s@localhost:1", "http://ines:%s-pass word@localhost:1",
                "http://ines:%s@localhost:x", "http://ines:%s%%zz@localhost:1", "http://ines:%s{x}@localhost:1",
                "http://ines:%s${x}@localhost:1", "http://ines:%s#{1/0}@localhost:1", "http://ines:%s[@localhost:1",
                "ht!tp://ines:%s@localhost:1", "ines:%s@localhost:1", "%s")) {
            StringWriter printed = new StringWriter();
            context("OLLAMA_BASE_URL=" + broken.formatted(PASSWORD)).run(context -> {
                if (context.getStartupFailure() != null) {
                    context.getStartupFailure().printStackTrace(new PrintWriter(printed));
                    return;
                }
                printed.append(context.getBean(AgentProperties.class).toString())
                        .append(RouteGraph.run(meter(context.getBean(ChatModel.class),
                                context.getBean(Runs.class).start()), "Cancel it.", null).toString());
            });
            assertThat(printed.toString()).as(broken).contains("FAILED (").doesNotContain(PASSWORD, "ines");
        }
    }

    private static ApplicationContextRunner context(String... environment) {
        return new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Bindings.class, ModelConfig.class, Runs.class)
                .withSystemProperties(environment);
    }
}
