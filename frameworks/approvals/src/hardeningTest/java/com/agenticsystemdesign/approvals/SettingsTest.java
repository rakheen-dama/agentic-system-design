package com.agenticsystemdesign.approvals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.agenticsystemdesign.approvals.metered.AgentProperties;
import com.agenticsystemdesign.approvals.metered.AgentProperties.Limits;
import com.agenticsystemdesign.approvals.metered.ModelConfig;
import com.agenticsystemdesign.approvals.web.ApprovalsController.LetterAnswer;
import dev.langchain4j.model.chat.ChatModel;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What goes to the model, limits that stand in application.yaml only, and where a password could be printed. */
class SettingsTest {

    private static final String PASSWORD = "FAKE-password";

    @EnableConfigurationProperties(AgentProperties.class)
    static class Bindings { }

    @Test
    void theAppAnswersOnThisMachineOnlyAndEveryRunHasALimit() {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        Properties settings = yaml.getObject();
        assertThat(settings).containsEntry("server.address", "127.0.0.1").containsEntry("server.port", 8138)
                .containsEntry("spring.datasource.url", "jdbc:h2:file:./data/box;WRITE_DELAY=0")
                .containsEntry("agent.model.name", "${OLLAMA_MODEL:qwen3.5:4b}")
                .containsEntry("agent.model.context-window", 8192)
                .containsEntry("agent.model.price.input", 0.10).containsEntry("agent.model.price.output", 0.50)
                .containsEntry("agent.run.budget-usd", "${AGENT_BUDGET_USD:0.02}")
                .containsEntry("agent.run.max-calls", 12).containsEntry("agent.run.max-time", "3m")
                .containsEntry("logging.level.dev.langchain4j", "warn");
    }

    /** The requests of the app itself, with other limits than the ones above. */
    @ParameterizedTest
    @ValueSource(strings = {"ours", "by-hand"})
    void aRequestKeepsToTheLimitsInTheSettings(String form) throws Exception {
        try (ModelServer server = new ModelServer(request -> ModelServer.says("Dear Imogen."))) {
            assertThat(write(form, Meters.client(server.url()), new Limits(0.0001, 12, Duration.ofMinutes(3))).stopped())
                    .isEqualTo("the run's budget doesn't cover this call");
            assertThat(server.received).isEmpty();
        }
        try (ModelServer server = new ModelServer(request -> ModelServer.neverEnds(20))) {
            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(20), () -> write(form, Meters.client(server.url()),
                    new Limits(0.02, 12, Duration.ofMillis(300)))).stopped()).startsWith("TIMED_OUT (after ");
            assertThat(server.received).hasSize(1);
        }
    }

    private static LetterAnswer write(String form, ChatModel client, Limits limits) {
        try (Theatre theatre = new Theatre()) {
            theatre.agent = new AgentProperties(Theatre.AGENT.model(), Theatre.AGENT.ollama(), limits);
            return theatre.letter(form, client);
        }
    }

    /**
     * The three forms ask the model the same: what differs is the code after its answer. And it reads our words only;
     * first-request.json is the whole request as LangChain4j 1.25.1 sends it.
     */
    @Test
    void theThreeFormsSendTheSameFirstRequest() throws Exception {
        JsonNode saved;
        try (var file = SettingsTest.class.getResourceAsStream("/first-request.json")) {
            saved = JsonMapper.shared().readTree(file);
        }
        for (String form : List.of("page", "ours", "by-hand")) {
            try (ModelServer server = new ModelServer(request -> ModelServer.says("Dear Imogen."))) {
                context(server.url()).run(context -> write(form, context.getBean(ChatModel.class)));
                assertThat(server.received).as(form).hasSize(1);
                assertThat(JsonMapper.shared().readTree(server.received.getFirst())).as(form).isEqualTo(saved);
            }
        }
    }

    /** Also one that holds what Spring takes for a placeholder or an expression, or that makes no URL at all. */
    @Test
    void anAddressWithAPasswordIsNotPrintedAnywhere() {
        for (String broken : List.of("http://ines:%s@localhost:1", "http://ines:%s-pass word@localhost:1",
                "http://ines:%s@localhost:x", "http://ines:%s%%zz@localhost:1", "http://ines:%s${x}@localhost:1",
                "http://ines:%s#{1/0}@localhost:1", "ht!tp://ines:%s@localhost:1", "ines:%s@localhost:1", "%s")) {
            StringWriter printed = new StringWriter();
            context(broken.formatted(PASSWORD)).run(context -> {
                if (context.getStartupFailure() != null) {
                    context.getStartupFailure().printStackTrace(new PrintWriter(printed));
                    return;
                }
                printed.append(context.getBean(AgentProperties.class).toString())
                        .append(write("ours", context.getBean(ChatModel.class)));
            });
            assertThat(printed.toString()).as(broken).contains("FAILED (").doesNotContain(PASSWORD, "ines");
        }
    }

    private static String write(String form, ChatModel client) {
        return write(form, client, Theatre.AGENT.run()).toString();
    }

    private static ApplicationContextRunner context(String ollama) {
        return new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Bindings.class, ModelConfig.class)
                .withSystemProperties("OLLAMA_BASE_URL=" + ollama);
    }
}
