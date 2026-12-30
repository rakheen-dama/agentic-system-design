package com.agenticsystemdesign.workflows.live;

import com.agenticsystemdesign.workflows.Failures;
import com.agenticsystemdesign.workflows.live.Sets.Cases;
import com.agenticsystemdesign.workflows.live.Sets.Version;
import com.agenticsystemdesign.workflows.metered.AgentProperties;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.metered.Run;
import dev.langchain4j.model.chat.ChatModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Asks every version every input, and saves each answer whole as it comes. Nothing is graded here. */
final class Measurement {

    /**
     * What made the results: the first line of their file.
     *
     * @param commit  with "-dirty" if a file was changed since
     * @param sources a hash of the code, the prompts and the questions
     */
    record Setup(String commit, String sources, String model, String settings, LocalDate day) {

        boolean isTheSameAs(Setup other) {
            return List.of(sources, model, settings).equals(List.of(other.sources, other.model, other.settings));
        }
    }

    /** @param threw why there is no answer, or null */
    record Result(String version, String temperature, String input, JsonNode answer, String threw, long ms,
                  List<Run.Call> calls) {

        boolean aCallFailed() {
            return calls.stream().anyMatch(call -> !call.outcome().startsWith("OK"));
        }
    }

    record Saved(Setup setup, List<Result> results) { }

    private static final JsonMapper JSON = JsonMapper.shared();

    private final ChatModel client;
    private final AgentProperties agent;
    private final Path folder;
    private final Runnable modelIsThere;

    /** @param modelIsThere throws if the model can't be reached at all */
    Measurement(ChatModel client, AgentProperties agent, Path folder, Runnable modelIsThere) {
        this.client = client;
        this.agent = agent;
        this.folder = folder;
        this.modelIsThere = modelIsThere;
    }

    /**
     * An older file is replaced when every answer is there, and not before. A failed call is a result, because a slip
     * of the model can end in one. But if the model is gone, nothing is measured.
     */
    <T> Saved measure(Cases<T> cases, Setup setup) throws IOException {
        Files.createDirectories(folder);
        Path unfinished = folder.resolve(cases.name() + ".unfinished");
        Files.writeString(unfinished, JSON.writeValueAsString(setup) + "\n");
        for (Version<T> version : cases.versions()) {
            for (String input : cases.inputs().keySet()) {
                for (int time = 0; time < version.times(); time++) {
                    Result result = ask(version, input, cases.inputs().get(input));
                    if (result.aCallFailed()) {
                        modelIsThere.run();
                    }
                    Files.writeString(unfinished, JSON.writeValueAsString(result) + "\n", StandardOpenOption.APPEND);
                }
            }
        }
        Files.move(unfinished, file(folder, cases), StandardCopyOption.REPLACE_EXISTING);
        return read(file(folder, cases));
    }

    static Path file(Path folder, Cases<?> cases) {
        return folder.resolve(cases.name() + ".jsonl");
    }

    static Saved read(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file);
        return new Saved(JSON.readValue(lines.getFirst(), Setup.class),
                lines.stream().skip(1).map(line -> JSON.readValue(line, Result.class)).toList());
    }

    private <T> Result ask(Version<T> version, String name, T input) {
        Run run = new Run("live", agent.run());
        MeteredModel model = new MeteredModel(client, run, agent.model().price(), Duration.ofSeconds(60));
        long start = System.nanoTime();
        JsonNode answer = null;
        String threw = null;
        try {
            answer = JSON.valueToTree(version.ask().apply(input, model));
        } catch (RuntimeException e) { // a bug of ours goes on as it is
            threw = Failures.why(e).orElseThrow(() -> e);
        }
        return new Result(version.name(), version.temperature(), name, answer, threw,
                Duration.ofNanos(System.nanoTime() - start).toMillis(), run.trace());
    }

    static String hashOf(Path... folders) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        for (Path folder : folders) {
            List<Path> files = new ArrayList<>();
            try (Stream<Path> all = Files.walk(folder)) {
                all.filter(Files::isRegularFile).sorted().forEach(files::add);
            }
            for (Path file : files) {
                hash.update((folder.relativize(file) + " " + Files.size(file) + "\n").getBytes());
                hash.update(Files.readAllBytes(file));
            }
        }
        return HexFormat.of().formatHex(hash.digest()).substring(0, 12);
    }
}
