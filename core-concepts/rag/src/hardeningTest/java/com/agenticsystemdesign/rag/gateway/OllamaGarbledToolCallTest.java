package com.agenticsystemdesign.rag.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ollama answers 500 when it can't parse the tool call the model wrote. That 500 is the model's mistake to fix
 * (not retried, counted as a malformed call); any other 500 is still a server error worth retrying.
 */
class OllamaGarbledToolCallTest {

    HttpServer server;

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void ollamasToolCallParseErrorIsAMalformedCallAndOtherServerErrorsAreRetried() throws Exception {
        ModelException garbled = callAgainst("{\"error\":\"XML syntax error on line 3: element <function> closed by "
                + "</parameter>\"}");
        assertThat(ModelException.isMalformedToolCall(garbled)).isTrue();
        assertThat(garbled.retryable()).isFalse();
        assertThat(garbled.maybeBilled()).isTrue();
        assertThat(ModelException.isMalformedToolCall(new ModelUnavailableException("gave up", garbled))).isTrue();

        ModelException crash = callAgainst("{\"error\":\"model runner has unexpectedly stopped\"}");
        assertThat(ModelException.isMalformedToolCall(crash)).isFalse();
        assertThat(crash.retryable()).isTrue();
    }

    private ModelException callAgainst(String body) throws Exception {
        if (server != null) {
            server.stop(0);
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(500, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        OllamaModel ollama = new OllamaModel(RestClient.builder(), JsonMapper.shared(),
                "http://127.0.0.1:" + server.getAddress().getPort(), "qwen3.5:4b", 8192, Duration.ofSeconds(2),
                Duration.ofSeconds(5));
        return catchThrowableOfType(ModelException.class,
                () -> ollama.complete(ModelRequest.of("run", "test", List.of(Message.user("hi")))));
    }
}
