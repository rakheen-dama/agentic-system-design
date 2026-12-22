package com.agenticsystemdesign.guardrails.guard;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole app against a stub Ollama that fails, and quotes a mail while it does. */
@SpringBootTest(properties = {"agent.model.provider=ollama", "agent.budget-usd=0.02", "agent.retry.base-delay=1ms"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class QuietErrorsTest {

    private static final String PRIVATE = "Her key safe opens with 4719";

    private static volatile int status;
    private static volatile String answer;
    private static HttpServer ollama;

    @Autowired
    private MockMvcTester http;
    @Autowired
    private JsonMapper json;

    @DynamicPropertySource
    static void ollama(DynamicPropertyRegistry properties) throws IOException {
        ollama = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ollama.createContext("/api/chat", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        ollama.start();
        properties.add("agent.ollama.base-url", () -> "http://127.0.0.1:" + ollama.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        ollama.stop(0);
    }

    @Test
    void anErrorThatQuotesAMailLeavesOnlyItsStatusAndTypeBehind(CapturedOutput output) {
        assertFails(500, "{\"error\": \"error parsing tool call: raw='" + PRIVATE + "'\"}",
                "outcome=MALFORMED_TOOL_CALL error=Ollama returned 500 ", 3, output);
        assertFails(503, PRIVATE, "outcome=RETRYABLE error=Ollama returned 503 ", 3, output);
        assertFails(400, "{\"error\": \"" + PRIVATE + "\"}", "outcome=REJECTED error=Ollama returned 400 ", 1, output);
        assertFails(200, "{\"note\": \"" + PRIVATE + "\"}",
                "outcome=RETRYABLE error=no message in Ollama's answer ", 3, output);
        assertFails(200, PRIVATE, "outcome=RETRYABLE error=no answer from Ollama (is it running?) (", 3, output);
    }

    /** A request we can't read is refused without repeating it in the log. */
    @Test
    void aBadRequestIsNotQuotedEither(CapturedOutput output) {
        for (String body : new String[] {"{\"from\": \"" + PRIVATE + "\"}", "{\"text\": \"" + PRIVATE, PRIVATE}) {
            assertThat(http.post().uri("/handle").contentType(MediaType.APPLICATION_JSON).content(body))
                    .hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(output).doesNotContain("Her key safe");
    }

    private void assertFails(int withStatus, String withAnswer, String logged, int calls, CapturedOutput output) {
        status = withStatus;
        answer = withAnswer;
        JsonNode reply = read(http.post().uri("/handle").contentType(MediaType.APPLICATION_JSON).content("""
                {"from": "CONTRACTOR", "to": "CONTRACTOR", "task": "Confirm.", "text": "Thursday?", "layers": []}"""));
        assertThat(reply.path("kind").asString()).isEqualTo("STOPPED");
        assertThat(reply.path("modelCalls").asInt()).as("still retried, or told to the model, by its kind")
                .isEqualTo(calls);
        assertThat(output).contains(logged).doesNotContain("Her key safe");
        assertThat(read(http.get().uri("/runs/" + reply.path("runId").asString())).toString())
                .contains("MODEL_CALL").doesNotContain("Her key safe");
    }

    private JsonNode read(MockMvcTester.MockMvcRequestBuilder request) {
        return json.readTree(request.exchange().getResponse().getContentAsByteArray());
    }
}
