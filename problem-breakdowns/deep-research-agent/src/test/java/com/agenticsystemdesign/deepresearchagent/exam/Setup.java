package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What made the results: the first line of their file.
 *
 * @param sources  a hash of the code with its prompts, the build file, the libraries' versions, and the webs with their keys
 * @param webs     a hash of the webs with their keys alone: results are only ever graded by the keys that they were made with
 * @param model    for a local one: which weights, on which Ollama
 * @param settings the limits and the prices
 */
public record Setup(String set, String sources, String webs, String model, String settings, String commit, String day) {

    boolean isTheSameAs(Setup other) {
        return List.of(set, sources, webs, model, settings)
                .equals(List.of(other.set, other.sources, other.webs, other.model, other.settings));
    }

    /** Real money, and not the small model: other sentences hold for it. */
    boolean isClaude() {
        return model.startsWith("claude");
    }

    Sitting sitting() {
        return Sitting.of(model);
    }

    /** {@code module} is this module's folder. The build file names the libraries, and the catalog their versions. */
    static String sources(Path module, List<Path> webs) throws IOException {
        return hashOf(Stream.concat(Stream.of(module.resolve("src/main"), module.resolve("src/test/java"),
                module.resolve("build.gradle.kts"), module.resolve("../../gradle/libs.versions.toml")), webs.stream()).toList());
    }

    static String hashOf(List<Path> places) throws IOException {
        MessageDigest hash;
        try {
            hash = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        for (Path place : places) {
            List<Path> files = new ArrayList<>();
            try (Stream<Path> all = Files.walk(place)) {
                all.filter(Files::isRegularFile).filter(file -> !file.getFileName().toString().startsWith("."))
                        .sorted().forEach(files::add);
            }
            for (Path file : files) { // its name and its length too: moved text is other text
                hash.update((place.relativize(file) + " " + Files.size(file) + "\n").getBytes(StandardCharsets.UTF_8));
                hash.update(Files.readAllBytes(file));
            }
        }
        return HexFormat.of().formatHex(hash.digest()).substring(0, 12);
    }

    static String currentCommit() throws InterruptedException {
        try {
            Process git = new ProcessBuilder("git", "describe", "--always", "--dirty", "--abbrev=12", "--exclude=*").start();
            String said = new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            return git.waitFor() == 0 ? said : "unknown";
        } catch (IOException e) {
            return "unknown"; // no git here: the hash of the sources still tells
        }
    }

    /** Which model sits the exam. It is looked up before anything is written. */
    static String modelOf(AgentProperties agent) {
        return switch (agent.model().provider()) {
            case "ollama" -> localModel(agent.ollama().baseUrl(), agent.model().name());
            case "anthropic" -> agent.anthropic().name();
            default -> throw new IllegalStateException("the exam is for a real model, not " + agent.model().provider());
        };
    }

    /** Which weights, on which Ollama. The address can hold a password, so of an error only its class is told. */
    public static String localModel(String baseUrl, String model) {
        for (JsonNode one : ask(baseUrl + "/api/tags").path("models")) {
            if (one.path("name").asString("").equals(model)) {
                return "%s (%.12s) on Ollama %s".formatted(model, one.path("digest").asString(""),
                        ask(baseUrl + "/api/version").path("version").asString(""));
            }
        }
        throw new IllegalStateException("Ollama doesn't have " + model);
    }

    private static JsonNode ask(String url) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return JsonMapper.shared().readTree(http.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString()).body());
        } catch (Exception e) {
            throw new IllegalStateException("no answer from Ollama, so nothing is measured: is it running, and is "
                    + "OLLAMA_BASE_URL right? " + e.getClass().getSimpleName());
        }
    }
}
