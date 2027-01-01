package com.agenticsystemdesign.deepresearchagent.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelException.Kind;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Claude Sonnet 5.6 can't do without thinking: the wire format and the limits, against a stub on this machine. */
class ThinkingModelTest {

    private static final String SONNET = "claude-sonnet-5-6";
    private static final int ROOM = 6_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ToolDefinition TOOL = new ToolDefinition("open_page", "One page.", JSON.readTree("""
            {"type": "object", "properties": {"page": {"type": "string"}}, "required": ["page"]}"""));
    private static final JsonNode SCHEMA = JSON.readTree("""
            {"type": "object", "properties": {"answer": {"type": "integer", "maximum": 9}}, "required": ["answer"]}""");
    private static final List<Message> ASKED = List.of(Message.system("Look."), Message.user("Who?"));
    private static final ModelRequest REQUEST = new ModelRequest("test", ASKED, List.of(TOOL), 500, null);
    private static final ModelRequest FORM = new ModelRequest("test", ASKED, 400, SCHEMA);
    private static final String TURN = """
            [{"type":"thinking","thinking":"","signature":"abc+/="},{"type":"redacted_thinking","data":"xyz"},\
            {"type":"text","text":"I look."},{"type":"thinking","thinking":"","signature":"def"},\
            {"type":"tool_use","id":"toolu_1","name":"open_page","input":{"page":"S1"}}]""";

    private volatile String answer;
    private volatile JsonNode sent;
    private HttpServer server;
    private AnthropicModel model;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            sent = JSON.readTree(exchange.getRequestBody().readAllBytes());
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        model = new AnthropicModel("no key", "http://127.0.0.1:" + server.getAddress().getPort(), SONNET, Duration.ofSeconds(10), JSON);
        answer = reply(TURN, "tool_use", 300, 250);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    /** @param written all its output tokens, and {@code thought} of them were thinking */
    private static String reply(String content, String stop, int written, int thought) {
        return """
                {"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-sonnet-5-6", "content": %s,
                 "stop_reason": "%s", "stop_sequence": null, "usage": {"input_tokens": 900, "output_tokens": %d,
                 "output_tokens_details": {"thinking_tokens": %d}}}""".formatted(content, stop, written, thought);
    }

    private static String text(String... texts) {
        return "[{\"type\": \"thinking\", \"thinking\": \"\", \"signature\": \"s\"}" + String.join("", List.of(texts).stream()
                .map(one -> ", " + JSON.createObjectNode().put("type", "text").put("text", one)).toList()) + "]";
    }

    @Test
    void itThinksAsLittleAsItCanInRoomOfItsOwn() {
        model.complete(REQUEST);
        assertThat(sent.path("model").asString()).isEqualTo(SONNET);
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(500 + ROOM);
        assertThat(sent.path("thinking")).isEqualTo(JSON.readTree("{\"type\": \"adaptive\"}"));
        assertThat(sent.path("output_config")).isEqualTo(JSON.readTree("{\"effort\": \"low\"}"));
        assertThat(sent.propertyNames()).as("nothing that it refuses, and no cache writes").containsExactlyInAnyOrder("model",
                "max_tokens", "thinking", "output_config", "messages", "system", "tools");

        answer = reply(text("{\"answer\": 1}"), "end_turn", 60, 50);
        model.complete(FORM);
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(400 + ROOM);
        assertThat(sent.path("output_config")).as("the form goes beside it").isEqualTo(JSON.readTree("""
                {"effort": "low", "format": {"type": "json_schema", "schema": {"type": "object", "required": ["answer"],
                 "additionalProperties": false, "properties": {"answer": {"type": "integer"}}}}}"""));
    }

    /** Through the gateway, as the agents' loop does it: signatures, empty thinking and the order included. */
    @Test
    void itsTurnGoesBackAsItCame() {
        ModelGateway gateway = new ModelGateway(model, ClaudeModel.SONNET.price, 32_768, new Retry(1, Duration.ZERO, Duration.ZERO));
        ModelResponse reply = gateway.complete(new Run("r", 1, 9), REQUEST);
        assertThat(reply.content()).isEqualTo("I look.");
        assertThat(reply.toolCalls()).hasSize(1);

        Message turn = reply.toMessage();
        ModelRequest next = new ModelRequest("test", List.of(ASKED.get(0), ASKED.get(1), turn,
                Message.toolResult(reply.toolCalls().getFirst(), "A page.")), List.of(TOOL), 500, null);
        gateway.complete(new Run("r", 1, 9), next);
        assertThat(sent.at("/messages/1")).isEqualTo(JSON.readTree("{\"role\": \"assistant\", \"content\": " + TURN + "}"));

        Message bare = Message.assistant(turn.content(), turn.toolCalls());
        ModelRequest without = new ModelRequest("test", List.of(ASKED.get(0), ASKED.get(1), bare, next.messages().getLast()),
                List.of(TOOL), 500, null);
        assertThat(model.estimateInput(next)).as("it reads its thinking again, and we pay for it")
                .isEqualTo(model.estimateInput(without) + 250);
    }

    @Test
    void ourLimitHoldsForWhatIsNoThinking() {
        answer = reply(text("{\"answer\": 1}"), "end_turn", 400 + 5_000, 5_000);
        assertThat(model.complete(FORM).finishReason()).as("however long it has thought").isEqualTo(FinishReason.STOP);
        answer = reply(text("{\"answer\": 1}"), "end_turn", 401 + 5_000, 5_000);
        assertThat(model.complete(FORM).finishReason()).as("one token too many").isEqualTo(FinishReason.LENGTH);
        answer = reply(TURN, "tool_use", 501, 0);
        assertThat(model.complete(REQUEST).finishReason()).as("none of its calls may run then").isEqualTo(FinishReason.LENGTH);
        answer = reply("[{\"type\": \"thinking\", \"thinking\": \"\", \"signature\": \"\"}]", "max_tokens", 6_400, 6_400);
        ModelResponse cutOff = model.complete(FORM);
        assertThat(cutOff.finishReason()).as("in the middle of its thinking").isEqualTo(FinishReason.LENGTH);
        assertThat(cutOff.content()).isEmpty();
        assertThat(cutOff.toMessage().asItCame()).as("half a thought never goes back").isNull();
        answer = answer.replace(", \"signature\": \"\"", "");
        assertThat(model.complete(FORM).finishReason()).as("and if it hasn't been signed yet").isEqualTo(FinishReason.LENGTH);
        answer = reply(text("x"), "end_turn", 900, 0).replaceAll("(?s),\\s*\"output_tokens_details\": \\{[^}]*}", "");
        assertThat(model.complete(FORM).finishReason()).as("a count that is missing is no thinking: it shows").isEqualTo(
                FinishReason.LENGTH);
    }

    /** Its documentation: an earlier text block can hold half a form. Words around a tool call all count. */
    @Test
    void theFormIsInItsLastTextAndATurnHasAllOfIts() {
        answer = reply(text("{\"answ", "{\"answer\": 1}"), "end_turn", 60, 50);
        assertThat(model.complete(FORM).content()).isEqualTo("{\"answer\": 1}");
        assertThat(model.complete(REQUEST).content()).isEqualTo("{\"answ{\"answer\": 1}");
    }

    @Test
    void aReplyThatDoesNotFitTheFormIsAskedForAgain() {
        answer = reply("[]", "schema_enforcement_failed", 60, 50);
        assertThat(catchThrowableOfType(ModelException.class, () -> model.complete(FORM)).kind()).isEqualTo(Kind.RETRYABLE);
    }

    // ── Money ────────────────────────────────────────────────────────

    @Test
    void thinkingIsPaidForAndItsRoomIsReserved() {
        Price price = ClaudeModel.SONNET.price;
        assertThat(price).isEqualTo(new Price(2.00, 10.00, 0.10));
        double worst = price.worstCase(model.estimateInput(REQUEST), 500 + ROOM);
        ModelGateway gateway = new ModelGateway(model, price, 32_768, new Retry(1, Duration.ZERO, Duration.ZERO));
        assertThatThrownBy(() -> gateway.complete(new Run("r", worst - 0.0001, 9), REQUEST)).isInstanceOf(LimitException.class);
        assertThat(sent).as("never sent").isNull();

        Run run = new Run("r", worst + 0.0001, 9);
        ModelResponse reply = gateway.complete(run, REQUEST);
        assertThat(reply.usage()).isEqualTo(new Usage(900, 300, 0, 250));
        assertThat(run.totals().costUsd()).isCloseTo((900 * 2.00 + 300 * 10.00) / 1e6, within(1e-12));
        assertThat(run.trace().getFirst().data()).containsEntry("thinkingTokens", 250).containsEntry("outputTokens", 300);
    }

    /** The window is ours: what doesn't fit for Haiku doesn't fit here, and nothing else. */
    @Test
    void roomForThinkingIsNotInTheWindow() {
        int fits = model.estimateInput(REQUEST) + 500;
        for (int window : new int[] {fits, fits - 1}) {
            ModelGateway gateway = new ModelGateway(model, ClaudeModel.SONNET.price, window, new Retry(1, Duration.ZERO, Duration.ZERO));
            if (window == fits) {
                assertThat(gateway.complete(new Run("r", 1, 9), REQUEST).toolCalls()).hasSize(1);
            } else {
                assertThatThrownBy(() -> gateway.complete(new Run("r", 1, 9), REQUEST)).isInstanceOf(LimitException.class);
            }
        }
    }

    @Test
    void aModelWithoutAPriceIsRefusedAndNotQuoted() {
        for (String other : List.of("claude-opus-5-6", "", "sk-FAKE-a-key-in-the-wrong-setting")) {
            assertThatIllegalStateException().isThrownBy(() -> new AnthropicModel("k", "http://127.0.0.1:1", other, Duration.ofSeconds(1),
                    JSON)).withMessage("agent.anthropic.name is no model that this module has a price for: claude-haiku-5-5, "
                            + "claude-sonnet-5-6");
        }
    }
}
