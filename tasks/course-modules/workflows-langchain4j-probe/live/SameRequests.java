package com.agenticsystemdesign.reflection.critic;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Briefs;
import com.agenticsystemdesign.reflection.gateway.*;
import com.agenticsystemdesign.reflection.lab.DraftSet;
import com.agenticsystemdesign.reflection.loop.ReflectionLoop;
import com.agenticsystemdesign.reflection.run.Run;
import com.agenticsystemdesign.reflection.version.VersionHistory;
import com.agenticsystemdesign.reflection.write.*;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.ollama.OllamaChatModel;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** No model: both reflection loops talk to one server that always answers the same, and their requests are compared field by field. */
public class SameRequests {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final List<JsonNode> SENT = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        Brief brief = new Briefs().find("skerra-gearbox").orElseThrow();
        String draft = new DraftSet().find("skerra-refund").orElseThrow().text();
        String quote = System.getenv("UNPROVEN") == null ? "your refund is automatic" : "words that are not in the notice"; // UNPROVEN=1: the repair, too
        String accuse = """
                {"OVERPROMISED": {"quote": "%s", "fact": "F5", "why": "w", "verdict": "VIOLATED"},
                 "CONTRADICTED": {"quote": "", "fact": "F1", "why": "w", "verdict": "OK"}}""".formatted(quote);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            JsonNode request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            SENT.add(request);
            String reply = request.has("format") ? accuse : draft + " Thank you.".repeat(SENT.size());
            byte[] body = JSON.writeValueAsBytes(Map.of("message", Map.of("role", "assistant", "content", reply), "done", true,
                    "done_reason", "stop", "prompt_eval_count", 10, "eval_count", 10));
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();

        ModelGateway gateway = new ModelGateway(new OllamaModel(org.springframework.web.client.RestClient.builder(), JSON, url, "m", 8192,
                Duration.ofSeconds(5), Duration.ofSeconds(5)), new Price(0.1, 0.5, 0.01), 8192, new Retry(1, Duration.ZERO, Duration.ZERO));
        new ReflectionLoop(new Writer(gateway), new Critic(gateway, JSON), new Reviser(gateway)).run(new Run("r", 1, 12), brief, draft);
        List<JsonNode> hand = List.copyOf(SENT);
        SENT.clear();
        LiveReflect.lc(brief, draft, new LiveReflect.Tap(model(url, 600, 0)), new LiveReflect.Tap(model(url, 400, 0.7)), new VersionHistory());

        System.out.println("requests: " + hand.size() + " and " + SENT.size());
        for (int i = 0; i < Math.min(hand.size(), SENT.size()); i++) {
            for (String field : List.of("messages", "format", "options", "think")) {
                JsonNode a = hand.get(i).path(field), b = SENT.get(i).path(field);
                System.out.println((i + 1) + " " + field + (a.equals(b) ? " equal" : " DIFFER\n   hand " + a + "\n   lc4j " + b));
            }
        }
        if (args.length > 0) { // the reviser's request of each version, for empty_stop.py, and the critic's
            JSON.writeValue(new java.io.File(args[0]), List.of(hand.get(1), SENT.get(1), hand.get(0), SENT.get(0)));
        }
        System.exit(0);
    }

    static OllamaChatModel model(String url, int maxTokens, double temperature) {
        return OllamaChatModel.builder().baseUrl(url).modelName("m").temperature(temperature).think(false).numCtx(8192).numPredict(maxTokens)
                .maxRetries(0).supportedCapabilities(Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA)).build();
    }
}
