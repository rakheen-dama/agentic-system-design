package com.agenticsystemdesign.codeexecution.exam;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Which weights answered, on which Ollama: a model's name alone can stand for others tomorrow. */
public final class LocalModel {

    private LocalModel() { }

    public static String describe(String baseUrl, String model) {
        for (JsonNode one : ask(baseUrl, "/api/tags").path("models")) {
            if (one.path("name").asString("").equals(model)) {
                return "%s (%.12s) on Ollama %s".formatted(model, one.path("digest").asString(""),
                        ask(baseUrl, "/api/version").path("version").asString(""));
            }
        }
        throw new IllegalStateException("Ollama doesn't have " + model);
    }

    /** The address can hold a password, and every exception here can quote it: only its class is told. */
    private static JsonNode ask(String baseUrl, String path) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return JsonMapper.builder().build().readTree(http.send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString()).body());
        } catch (Exception e) {
            throw new IllegalStateException("no answer from Ollama: is it running, and is OLLAMA_BASE_URL right? "
                    + e.getClass().getSimpleName());
        }
    }
}
