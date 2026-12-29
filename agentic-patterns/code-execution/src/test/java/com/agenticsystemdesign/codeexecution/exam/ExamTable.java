package com.agenticsystemdesign.codeexecution.exam;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.analyst.Outside;
import com.agenticsystemdesign.codeexecution.exam.Exam.Outcome;
import com.agenticsystemdesign.codeexecution.exam.Exam.Result;
import com.agenticsystemdesign.codeexecution.exam.Exam.Version;
import com.agenticsystemdesign.codeexecution.exam.ExamSet.Kind;
import com.agenticsystemdesign.codeexecution.exam.ReadersSheet.Grade;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import com.agenticsystemdesign.codeexecution.shop.CustomersBook;
import com.agenticsystemdesign.codeexecution.shop.VanApp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

/**
 * Prints the tables from the saved results and the reader's grades. No model is asked.
 *
 * <pre>./gradlew :agentic-patterns:code-execution:examTable -q -Pexam=held-out-qwen3.5-4b</pre>
 */
final class ExamTable {

    static final VanApp SECOND_VAN = new VanApp("/second-month/deliveries.csv");
    static final CustomersBook SECOND_BOOK = new CustomersBook("/second-month/customers.csv");

    private final ExamSet set;
    private final Results results;
    private final Map<Result, Grade> grades;

    ExamTable(ExamSet set, Results results, Map<Result, Grade> grades) {
        if (!results.setup().key().equals(set.hash())) {
            throw new IllegalStateException("these results belong to key file " + results.setup().key() + ", and this is "
                    + set.hash());
        }
        this.set = set;
        this.results = results;
        this.grades = grades;
    }

    static ExamSet set(String name) throws IOException {
        return ExamSet.read(name, new QueryTool(Shop.VAN, Shop.BOOK), new QueryTool(SECOND_VAN, SECOND_BOOK));
    }

    /** @param args the set's name, its results, and the reader's grades */
    public static void main(String[] args) throws IOException {
        ExamSet set = set(args[0]);
        System.out.println("The key file is in order: " + set.questions().size() + " questions, key " + set.hash());
        Path results = Path.of(args[1]);
        if (!Files.exists(results)) {
            System.out.println("There are no results in " + results + " yet");
            return;
        }
        Results saved = Results.read(results);
        Path grades = Path.of(args[2]);
        if (Files.exists(grades)) {
            new ExamTable(set, saved, new ReadersSheet(set, saved).grades(grades)).lines().forEach(System.out::println);
        } else {
            System.out.println("Nobody has graded them yet: " + grades + " isn't there");
        }
    }

    List<String> lines() {
        List<String> lines = new ArrayList<>();
        Results.Setup setup = results.setup();
        lines.add("%s, %s; code %s, key %s, seed %d, started %s".formatted(setup.model(), setup.settings(), setup.code(),
                setup.key(), setup.seed(), setup.day()));
        long asked = results.results().stream().filter(one -> one.month() == 1).count();
        if (asked < set.size()) {
            lines.add("INCOMPLETE: %d of %d results. Start liveTest again: it goes on from here".formatted(asked, set.size()));
        }
        lines.addAll(table("All questions", one -> true));
        for (Kind kind : Kind.values()) {
            Set<String> ids = set.questions().stream().filter(one -> one.kind() == kind).map(ExamSet.Question::id)
                    .collect(Collectors.toSet());
            if (!ids.isEmpty()) {
                lines.addAll(table(kind.title, one -> ids.contains(one.id())));
            }
        }
        lines.addAll(costs());
        return lines;
    }

    /** Every answer to the questions that go step by step, as {@code demo.sh steps} prints them. Nobody has to grade them. */
    static List<String> stepByStep(ExamSet set, Results results) {
        List<String> lines = new ArrayList<>(List.of("A saved run: " + results.setup().model() + ", " + results.setup().day()));
        for (ExamSet.Question question : set.questions()) {
            if (question.kind() == Kind.STEPS) {
                lines.addAll(List.of("", question.question(), "The right answer: " + question.rightAnswer(1)));
                results.results().stream().filter(one -> one.month() == 1 && one.id().equals(question.id()))
                        .sorted(Comparator.comparing(Result::version)).forEach(one -> lines.addAll(List.of(
                                "- " + (one.version() == Version.QUERY ? "the query" : "the program") + ", " + switch (one.outcome()) {
                                    case ANSWER -> "not checked:";
                                    case SAYS_IT_CANT -> "the model says that it can't tell:";
                                    case NO_ANSWER -> "no answer:";
                                }, Outside.show(one.text()))));
            }
        }
        return lines;
    }

    private List<String> table(String title, Predicate<Result> which) {
        List<String> lines = new ArrayList<>(List.of("", title + ":", "",
                "| Version | right | wrong, and nothing says so | says that it can't | no answer | right in March, not in the "
                        + "second month |", "|---|---|---|---|---|---|"));
        for (Version version : Version.values()) {
            List<Result> all = results.results().stream().filter(which).filter(one -> one.version() == version).toList();
            List<Result> march = all.stream().filter(one -> one.month() == 1).toList();
            List<Result> right = march.stream().filter(one -> grades.get(one) == Grade.RIGHT).toList();
            List<Result> second = all.stream().filter(one -> one.month() == 2
                    && right.stream().anyMatch(it -> it.id().equals(one.id()))).toList();
            long luck = second.stream().filter(one -> grades.get(one) != Grade.RIGHT).count();
            lines.add("| %s | %d | %d | %d | %d | %s |".formatted(version.title, right.size(), count(march, Grade.WRONG),
                    count(march, Grade.SAYS_IT_CANT), march.stream().filter(one -> one.outcome() == Outcome.NO_ANSWER).count(),
                    second.isEmpty() ? "-" : luck + " of " + second.size()));
        }
        return lines;
    }

    private long count(List<Result> all, Grade grade) {
        return all.stream().filter(one -> grades.get(one) == grade).count();
    }

    private List<String> costs() {
        List<String> lines = new ArrayList<>(List.of("", "Per question:", "",
                "| Version | calls | seconds | tokens in | tokens out | $ |", "|---|---|---|---|---|---|"));
        for (Version version : Version.values()) {
            lines.add(String.format(Locale.ROOT, "| %s | %.1f | %.1f | %.0f | %.0f | %.6f |", version.title,
                    mean(version, one -> one.cost().calls()), mean(version, one -> one.cost().seconds()),
                    mean(version, one -> one.cost().inputTokens()), mean(version, one -> one.cost().outputTokens()),
                    mean(version, one -> one.cost().usd())));
        }
        lines.add(String.format(Locale.ROOT, "All starts together: $%.4f", results.spentUsd()));
        return lines;
    }

    private double mean(Version version, ToDoubleFunction<Result> what) {
        return results.results().stream().filter(one -> one.version() == version && one.month() == 1).mapToDouble(what)
                .average().orElse(0);
    }
}
