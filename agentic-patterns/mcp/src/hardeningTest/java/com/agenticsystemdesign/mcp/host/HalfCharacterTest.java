package com.agenticsystemdesign.mcp.host;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.mcp.Workshop;
import com.agenticsystemdesign.mcp.agent.AgentLoop;
import com.agenticsystemdesign.mcp.agent.AgentReply;
import com.agenticsystemdesign.mcp.gateway.Message;
import com.agenticsystemdesign.mcp.gateway.ModelGateway;
import com.agenticsystemdesign.mcp.gateway.ModelRequest;
import com.agenticsystemdesign.mcp.gateway.OllamaModel;
import com.agenticsystemdesign.mcp.gateway.Price;
import com.agenticsystemdesign.mcp.gateway.Retry;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Half an emoji, from our own cut or from a server, isn't valid text. It must not break the request to the model. */
class HalfCharacterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String HALF = "\ud83d"; // the first of the two chars of an emoji

    @Test
    void halfACharacterInAResultDoesNotStopTheRun() throws IOException {
        List<JsonNode> requests = new CopyOnWriteArrayList<>();
        HttpServer ollama = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ollama.createContext("/api/chat", exchange -> {
            requests.add(JSON.readTree(exchange.getRequestBody().readAllBytes()));
            String message = requests.size() == 1
                    ? "{\"tool_calls\": [{\"function\": {\"name\": \"odd__long\", \"arguments\": {}}}]}"
                    : "{\"content\": \"Done.\"}";
            byte[] answer = ("{\"message\": " + message + "}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        ollama.start();
        try (OddServer odd = new OddServer()) {
            odd.offer("long", () -> OddServer.text("x".repeat(OutsideText.MAX_CHARACTERS - 1) + "\ud83d\ude80 and more"));
            Approvals approvals = new Approvals(List.of(odd.connect()));
            approvals.review().tools().forEach(card -> approvals.approve(card.fingerprint()));
            OllamaModel model = new OllamaModel(RestClient.builder(), JSON,
                    "http://127.0.0.1:" + ollama.getAddress().getPort(), "stub", 8_192, Workshop.TIMEOUT, Workshop.TIMEOUT);
            AgentLoop agent = new AgentLoop(new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8_192,
                    new Retry(1, Duration.ZERO, Duration.ZERO)), approvals);

            AgentReply reply = agent.ask(Workshop.run(), "Go on", false);

            assertThat(reply.text()).isEqualTo("Done.");
            assertThat(reply.calls()).containsExactly("odd__long");
            assertThat(lastMessage(requests.getLast())).as("cut in the middle of it").contains("x" + HALF + "\n(cut: ");

            // A server can send one too, written as an escape. (OddServer can't: this SDK's server sends a ? instead.)
            CallToolResult half = OddServer.text(JSON.readValue("\"a\\ud83db\"", String.class));
            model.complete(new ModelRequest("test", List.of(Message.user(OutsideText.of("odd", half))), List.of(), 50,
                    false, null, null));
            assertThat(lastMessage(requests.getLast())).contains("a" + HALF + "b");
        } finally {
            ollama.stop(0);
        }
    }

    private static String lastMessage(JsonNode request) {
        JsonNode messages = request.path("messages");
        return messages.get(messages.size() - 1).path("content").asString();
    }
}
