package com.agenticsystemdesign.workflows.live;

import com.agenticsystemdesign.workflows.Failures;
import com.agenticsystemdesign.workflows.live.Grades.Grade;
import com.agenticsystemdesign.workflows.metered.AgentProperties;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.metered.Run;
import dev.langchain4j.model.chat.ChatModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;

/** Asks every version every input, saves each result as it comes, and makes the table from what was saved. */
final class Measurement {

    /** One version of a workflow, asked once and graded. */
    interface Version<T> {
        Grade ask(T input, MeteredModel model, Run run);
    }

    record Result(String version, String input, Outcome outcome, String got, long ms, List<Run.Call> calls) { }

    private static final JsonMapper JSON = JsonMapper.shared();

    private final ChatModel client;
    private final AgentProperties agent;
    private final Path folder;

    Measurement(ChatModel client, AgentProperties agent, Path folder) {
        this.client = client;
        this.agent = agent;
        this.folder = folder;
    }

    /** @return the results as they are in the file */
    <T> List<Result> measure(String set, int times, Map<String, T> inputs, Map<String, Version<T>> versions)
            throws IOException {
        Files.createDirectories(folder);
        Path file = folder.resolve(set + ".jsonl");
        Files.writeString(file, "");
        for (var version : versions.entrySet()) {
            for (var input : inputs.entrySet()) {
                for (int time = 0; time < times; time++) {
                    Result result = ask(version.getKey(), version.getValue(), input.getKey(), input.getValue());
                    Files.writeString(file, JSON.writeValueAsString(result) + "\n", StandardOpenOption.APPEND);
                }
            }
        }
        List<Result> saved = new ArrayList<>();
        for (String line : Files.readAllLines(file)) {
            saved.add(JSON.readValue(line, Result.class));
        }
        return saved;
    }

    private <T> Result ask(String name, Version<T> version, String inputName, T input) {
        Run run = new Run(name, agent.run());
        MeteredModel model = new MeteredModel(client, run, agent.model().price(), Duration.ofSeconds(60));
        long start = System.nanoTime();
        Grade grade;
        try {
            grade = version.ask(input, model, run);
        } catch (RuntimeException e) { // the tutorial's forms throw; a bug of ours goes on as it is
            grade = Grades.noResult(run, Failures.why(e).orElseThrow(() -> e));
        }
        long ms = Duration.ofNanos(System.nanoTime() - start).toMillis();
        return new Result(name, inputName, grade.outcome(), grade.got(), ms, run.trace());
    }

    /** One line for each version, and above it what came of every input. Nothing but the results goes in. */
    static List<String> table(String title, List<Result> results) {
        List<String> lines = new ArrayList<>(List.of("== " + title));
        var versions = results.stream().collect(
                Collectors.groupingBy(Result::version, LinkedHashMap::new, Collectors.toList()));
        versions.forEach((version, all) -> all.stream().collect(
                Collectors.groupingBy(Result::input, LinkedHashMap::new, Collectors.toList()))
                .forEach((input, same) -> {
                    lines.add(version + ": " + input);
                    same.stream().collect(Collectors.groupingBy(one -> one.outcome().text + " (" + one.got() + ")",
                            LinkedHashMap::new, Collectors.counting()))
                            .forEach((what, times) -> lines.add("    " + times + " x " + what));
                }));
        lines.addAll(List.of("", "| Version | Cases | Came to | First agent's tokens, read / written | Calls | "
                + "Seconds a case |", "|---|---|---|---|---|---|"));
        versions.forEach((version, all) -> {
            Map<Outcome, Long> outcomes = all.stream()
                    .collect(Collectors.groupingBy(Result::outcome, TreeMap::new, Collectors.counting()));
            lines.add(String.format(Locale.ROOT, "| %s | %d | %s | %,d / %,d | %d | %.1f |", version, all.size(),
                    outcomes.entrySet().stream().map(one -> one.getValue() + " " + one.getKey().text)
                            .collect(Collectors.joining("<br>")),
                    all.stream().flatMap(Measurement::firstAgent).mapToLong(call -> tokens(call.input())).sum(),
                    all.stream().flatMap(Measurement::firstAgent).mapToLong(call -> tokens(call.output())).sum(),
                    all.stream().mapToInt(one -> one.calls().size()).sum(),
                    all.stream().mapToLong(Result::ms).average().orElse(0) / 1000));
        });
        return lines;
    }

    /** The router, the facts reader or the section reviewer, repairs included: what the hand-written versions count. */
    private static Stream<Run.Call> firstAgent(Result result) {
        return result.calls().stream().filter(call -> call.agent().equals(result.calls().getFirst().agent()));
    }

    private static int tokens(Integer reported) {
        return reported == null ? 0 : reported;
    }
}
