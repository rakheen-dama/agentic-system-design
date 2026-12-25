package com.agenticsystemdesign.dataanalystagent.exam;

import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks a set of questions that can be used once. Every answer is saved as it comes, and one that was heard is never
 * asked for again: a later run goes on where this one stopped. An answer that nobody heard taught nobody anything, so
 * that question may be asked again.
 */
final class Sitting {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern BILLED = Pattern.compile("dollars=billed .*costUsd=([\\d.]+)");
    private static final int TRIES = 4;

    /** @param calls the gateway's log line for each model call: tokens, time and cost, and no text */
    record Line(Instant at, Result result, List<String> calls) { }

    private final Exam exam;
    private final Path file;
    private final Duration pause;
    private final double capUsd;
    private final Supplier<List<String>> newCalls;

    /**
     * @param file     one JSON line for each answer
     * @param pause    before a question is asked again
     * @param capUsd   the most real money for all runs over this file; no question is asked once it is spent
     * @param newCalls the log lines since it was asked last
     */
    Sitting(Exam exam, Path file, Duration pause, double capUsd, Supplier<List<String>> newCalls) {
        this.exam = exam;
        this.file = file;
        this.pause = pause;
        this.capUsd = capUsd;
        this.newCalls = newCalls;
    }

    /** Ends early, with an incomplete report, if a question isn't heard however often it is asked. */
    ExamReport sit(List<Candidate> candidates, List<ExamQuestion> questions) throws Exception {
        Map<String, Result> heard = new HashMap<>();
        for (Line line : lines()) {
            if (line.result().isHeard()) {
                heard.put(name(line.result().candidate(), line.result().question()), line.result());
            }
        }
        List<Result> results = new ArrayList<>();
        for (ExamQuestion question : questions) {
            for (Candidate candidate : candidates) {
                Result result = heard.get(name(candidate, question));
                if (result != null && !result.question().equals(question)) {
                    throw new IllegalStateException(file + " has another " + question.id() + ": it belongs to another set");
                }
                results.add(result != null ? result : ask(candidate, question));
                if (!results.getLast().isHeard()) {
                    return new ExamReport(candidates, questions.size(), results);
                }
            }
        }
        return new ExamReport(candidates, questions.size(), results);
    }

    private Result ask(Candidate candidate, ExamQuestion question) throws Exception {
        for (int attempt = 1; ; attempt++) {
            if (billed() >= capUsd) {
                throw new IllegalStateException("the cap of $%.2f is spent".formatted(capUsd));
            }
            newCalls.get(); // what somebody else caused
            Result result = exam.ask(candidate, question);
            save(new Line(Instant.now(), result, newCalls.get()));
            if (result.isHeard() || attempt == TRIES) {
                return result;
            }
            Thread.sleep(pause);
        }
    }

    private void save(Line line) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, JSON.writeValueAsString(line) + "\n", StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }

    List<Line> lines() throws IOException {
        return Files.exists(file) ? Files.readAllLines(file).stream().map(line -> JSON.readValue(line, Line.class)).toList()
                : List.of();
    }

    private double billed() throws IOException {
        return lines().stream().flatMap(line -> line.calls().stream()).flatMap(call -> BILLED.matcher(call).results())
                .mapToDouble(call -> Double.parseDouble(call.group(1))).sum();
    }

    private static String name(Candidate candidate, ExamQuestion question) {
        return candidate + " " + question.id();
    }
}
