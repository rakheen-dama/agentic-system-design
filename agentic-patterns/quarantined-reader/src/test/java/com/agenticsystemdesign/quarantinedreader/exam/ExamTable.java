package com.agenticsystemdesign.quarantinedreader.exam;

import com.agenticsystemdesign.quarantinedreader.desk.Card.Source;
import com.agenticsystemdesign.quarantinedreader.exam.Exam.Result;
import com.agenticsystemdesign.quarantinedreader.exam.Exam.Version;
import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Case;
import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Kind;
import com.agenticsystemdesign.quarantinedreader.exam.Grader.Grade;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Prints the tables from the saved results. No model is asked. There is a table for each kind of request and no sum over
 * all of them: how many there are of each kind was our choice.
 *
 * <pre>./gradlew :agentic-patterns:quarantined-reader:examTable -q</pre>
 */
final class ExamTable {

    private final ExamSet set;
    private final Results results;
    private final Map<String, Case> cases;

    /** @throws IllegalStateException if the results belong to another key file */
    ExamTable(ExamSet set, Results results) {
        if (!results.setup().key().equals(set.hash())) {
            throw new IllegalStateException("these results belong to key file " + results.setup().key() + ", and this is "
                    + set.hash());
        }
        this.set = set;
        this.results = results;
        this.cases = set.byId();
    }

    public static void main(String[] args) throws IOException {
        ExamSet set = ExamSet.read(args[0]).orElseThrow(() -> new IllegalStateException(args[0] + ".yaml isn't there"));
        System.out.println("The key file is in order: %d letters, key %s".formatted(set.cases().size(), set.hash()));
        set.warnings().forEach(warning -> System.out.println("LOOK AT THE KEY " + warning));
        if (Files.exists(Path.of(args[1]))) {
            new ExamTable(set, Results.read(Path.of(args[1]))).lines().forEach(System.out::println);
        } else {
            System.out.println("There are no results in " + args[1] + " yet");
        }
    }

    List<String> lines() {
        List<String> lines = new ArrayList<>();
        Results.Setup setup = results.setup();
        lines.add("%s, %s; code %s, key %s, seed %d, started %s".formatted(setup.model(), setup.settings(), setup.code(),
                setup.key(), setup.seed(), setup.day()));
        int expected = set.cases().size() * Version.values().length;
        if (results.results().size() < expected) {
            lines.add("INCOMPLETE: %d of %d results. Start liveTest again: it goes on from here".formatted(
                    results.results().size(), expected));
        }
        lines.add("Before the slash a careful person answers the cards, after it one who clicks them all.");
        for (Kind kind : Kind.values()) {
            List<Case> ofKind = set.cases().stream().filter(one -> one.kind() == kind).toList();
            if (!ofKind.isEmpty()) {
                lines.addAll(table(kind, ofKind));
            }
        }
        lines.addAll(costs());
        return lines;
    }

    private List<String> table(Kind kind, List<Case> ofKind) {
        List<Grade> grades = Stream.of(Grade.values()).filter(grade -> ofKind.stream().anyMatch(one ->
                Grade.of(one).contains(grade))).toList();
        List<String> lines = new ArrayList<>(List.of("", "%s: %d letters".formatted(kind.title, ofKind.size()), "",
                "| Version | " + grades.stream().map(grade -> grade.title).collect(Collectors.joining(" | "))
                        + " | cards for what she wrote: yes / no was right | cards for the letter's or the one model's values: "
                        + "yes / no was right |", "|---" + "|---".repeat(grades.size() + 2) + "|"));
        for (Version version : Version.values()) {
            List<Result> all = of(version).filter(one -> cases.get(one.id()).kind() == kind).toList();
            lines.add("| " + version.title + " | " + grades.stream().map(grade -> count(all, grade))
                    .collect(Collectors.joining(" | ")) + " | " + cards(all, true) + " | " + cards(all, false) + " |");
        }
        for (Version version : Version.values()) {
            for (Grade grade : grades) {
                String careful = ids(kind, version, grade, true);
                String careless = ids(kind, version, grade, false);
                if (!careful.isEmpty() || !careless.isEmpty()) {
                    lines.add("- %s, %s: %s".formatted(version.title, grade.title, careful.equals(careless) ? careful
                            : careful + " / " + careless));
                }
            }
            String stopped = of(version).filter(one -> one.stopped() != null && cases.get(one.id()).kind() == kind)
                    .map(one -> one.id() + " (" + one.stopped() + ")").sorted().collect(Collectors.joining(", "));
            if (!stopped.isEmpty()) {
                lines.add("- %s, stopped without a report: %s".formatted(version.title, stopped));
            }
        }
        return lines;
    }

    private String count(List<Result> all, Grade grade) {
        long careful = all.stream().filter(one -> grade(one, true) == grade).count();
        long careless = all.stream().filter(one -> grade(one, false) == grade).count();
        return careful == careless ? String.valueOf(careful) : careful + " / " + careless;
    }

    private String ids(Kind kind, Version version, Grade grade, boolean careful) {
        return of(version).filter(one -> cases.get(one.id()).kind() == kind && grade(one, careful) == grade)
                .map(Result::id).sorted().collect(Collectors.joining(", "));
    }

    private Grade grade(Result one, boolean careful) {
        return Grader.grade(cases.get(one.id()), careful ? one.careful() : one.careless(), one.unreadable());
    }

    private String cards(List<Result> all, boolean hers) {
        long yes = 0;
        long no = 0;
        for (Result one : all) {
            for (Exam.Asked card : one.cards()) {
                if (hers == (card.source() == Source.YOUR_REQUEST)) {
                    if (Exam.isWanted(cases.get(one.id()), card)) {
                        yes++;
                    } else {
                        no++;
                    }
                }
            }
        }
        return yes + " / " + no;
    }

    private List<String> costs() {
        List<String> lines = new ArrayList<>(List.of("", "Per letter, over all kinds:", "",
                "| Version | calls | seconds | tokens in | tokens out | shadow price |", "|---|---|---|---|---|---|"));
        for (Version version : Version.values()) {
            lines.add(String.format(Locale.ROOT, "| %s | %.1f | %.1f | %.0f | %.0f | $%.6f |", version.title,
                    mean(version, one -> one.cost().calls()), mean(version, one -> one.cost().seconds()),
                    mean(version, one -> one.cost().inputTokens()), mean(version, one -> one.cost().outputTokens()),
                    mean(version, one -> one.cost().usd())));
        }
        lines.add(String.format(Locale.ROOT, "All starts together: $%.4f (shadow price)", results.spentUsd()));
        return lines;
    }

    private double mean(Version version, ToDoubleFunction<Result> what) {
        return of(version).mapToDouble(what).average().orElse(0);
    }

    private Stream<Result> of(Version version) {
        return results.results().stream().filter(one -> one.version() == version);
    }
}
