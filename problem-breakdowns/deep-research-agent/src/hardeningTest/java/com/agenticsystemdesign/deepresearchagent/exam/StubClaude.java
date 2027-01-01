package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.ToolCall;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Claude's API on this machine, for a whole exam. It answers as {@link ExamTest#answer} does, and keeps what it was sent. As Claude
 * Sonnet 5.6 it thinks, and refuses what that model refuses: thinking turned off, a temperature, and a turn of its own that comes
 * back changed, or behind something that has changed (checked against its documentation on 2027-01-01).
 */
final class StubClaude implements AutoCloseable {

    /** Stands in every error, next to the key: none of it may turn up anywhere. */
    static final String ITS_OWN_WORDS = "provider's own words";
    static final int THOUGHT = 150;
    private static final JsonMapper JSON = JsonMapper.shared();

    record Reply(int status, String body) { }

    /** What it said in one turn, and everything that stood before it. */
    private record Turn(JsonNode content, String before) { }

    final List<String> received = new ArrayList<>();
    /** Asked first; null for the usual answer. */
    Function<JsonNode, Reply> instead = body -> null;
    private final Map<String, Turn> turns = new HashMap<>();
    private final HttpServer server;

    StubClaude() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", this::answer);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private synchronized void answer(HttpExchange exchange) throws IOException {
        String sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        received.add(sent);
        JsonNode body = JSON.readTree(sent);
        Reply reply = instead.apply(body);
        if (reply == null) {
            reply = thinks(body) && isRefused(body) ? error(400, "invalid_request_error") : usual(body);
        }
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    static Reply error(int status, String type) {
        return new Reply(status, "{\"type\": \"error\", \"error\": {\"type\": \"%s\", \"message\": \"%s %s\"}}".formatted(type,
                ITS_OWN_WORDS, "FAKE-key-for-a-test"));
    }

    private static boolean thinks(JsonNode body) {
        return body.path("model").asString().equals("claude-sonnet-5-6");
    }

    private boolean isRefused(JsonNode body) {
        if (!body.at("/thinking/type").asString("").equals("adaptive") || body.has("temperature")) {
            return true;
        }
        JsonNode messages = body.path("messages");
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i).path("role").asString().equals("assistant")) {
                String id = messages.get(i).path("content").valueStream().map(block -> block.path("id").asString(""))
                        .filter(one -> !one.isEmpty()).findFirst().orElse("");
                Turn turn = turns.get(id);
                if (turn == null || !turn.content().equals(messages.get(i).path("content")) || !turn.before().equals(before(body, i))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String before(JsonNode body, int message) {
        return body.path("system") + " " + body.path("tools") + body.path("messages").valueStream().limit(message).toList();
    }

    /** Which of the exam's calls it is: the words of {@link ModelRequest#purpose}. */
    static String purpose(JsonNode body) {
        JsonNode form = body.at("/output_config/format/schema/properties");
        return body.has("tools") ? "agent" : form.has("rows") ? "one prompt" : form.has("independent_sources") ? "answer"
                : form.has("takes_back") ? "still" : form.has("who_found_out") ? "how" : form.has("in_short") ? "what"
                : body.at("/messages/0/content").asString("").equals("Say yes.") ? "one word"
                : body.path("system").asString("").startsWith("You write a report") ? "report" : "propose";
    }

    private Reply usual(JsonNode body) {
        List<Message> messages = new ArrayList<>();
        body.path("messages").forEach(one -> messages.add(one.path("role").asString().equals("assistant") ? Message.assistant("")
                : Message.user(one.path("content").asString(""))));
        ModelResponse answer = ExamTest.answer(new ModelRequest(purpose(body), messages, 1, null));
        ArrayNode content = JSON.createArrayNode();
        boolean thought = thinks(body) && received.size() % 3 != 0; // now and then it doesn't think
        if (thought) {
            content.addObject().put("type", "thinking").put("thinking", "").put("signature", "signed-" + received.size());
        }
        if (!answer.content().isEmpty()) {
            content.addObject().put("type", "text").put("text", answer.content());
        }
        for (ToolCall call : answer.toolCalls()) {
            content.addObject().put("type", "tool_use").put("id", "toolu_" + received.size()).put("name", call.name())
                    .set("input", call.arguments());
            turns.put("toolu_" + received.size(), new Turn(content, before(body, body.path("messages").size())));
        }
        return reply(content, answer.toolCalls().isEmpty() ? "end_turn" : "tool_use", 40, thought ? THOUGHT : 0);
    }

    static Reply reply(ArrayNode content, String stop, int said, int thought) {
        ObjectNode message = JSON.createObjectNode().put("id", "msg_1").put("type", "message").put("role", "assistant")
                .put("model", "claude").put("stop_reason", stop).putNull("stop_sequence");
        message.set("content", content);
        message.putObject("usage").put("input_tokens", 1_000).put("output_tokens", said + thought)
                .putObject("output_tokens_details").put("thinking_tokens", thought);
        return new Reply(200, message.toString());
    }

    /** All its room is used up, and it hasn't said a word. */
    static Reply cutOffWhileThinking(int thought) {
        ArrayNode content = JSON.createArrayNode();
        content.addObject().put("type", "thinking").put("thinking", "").put("signature", "");
        return reply(content, "max_tokens", 0, thought);
    }
}
