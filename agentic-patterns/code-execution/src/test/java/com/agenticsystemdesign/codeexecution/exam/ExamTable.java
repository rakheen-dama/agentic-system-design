package com.agenticsystemdesign.codeexecution.exam;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.exam.Exam.Cost;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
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

    private ExamTable() { }

    static ExamSet set(String name) throws IOException {
        return ExamSet.read(name, new QueryTool(Shop.VAN, Shop.BOOK), new QueryTool(SECOND_VAN, SECOND_BOOK));
    }

    /** @param args the set's name, its results, and the reader's grades */
    public static void main(String[] args) throws IOException {
        ExamSet set = set(args[0]);
        System.out.println("The key file is in order: " + set.questions().size() + " questions, key " + set.hash());
        Path results = Path.of(args[1]);
        Path grades = Path.of(args[2]);
        if (!Files.exists(results)) {
            System.out.println("There are no results in " + results + " yet");
        } else if (!Files.exists(grades)) {
            System.out.println("Nobody has graded them yet: " + grades + " isn't there");
        } else {
            print(set, Results.read(results), grades).forEach(System.out::println);
        }
    }

    static List<String> print(ExamSet set, Results saved, Path grades) throws IOException {
        Results.Setup setup = saved.setup();
        if (!setup.key().equals(set.hash())) {
            throw new IllegalStateException("these results belong to key file " + setup.key() + ", and this is " + set.hash());
        }
        List<String> lines = new ArrayList<>();
        lines.add("%s, %s; code %s, key %s, started %s".formatted(setup.model(), setup.settings(), setup.code(), setup.key(),
                setup.day()));
        List<String> missing = missing(set, saved.results());
        if (!missing.isEmpty()) {
            lines.add("INCOMPLETE. Start liveTest again, and it goes on from here. Missing: " + String.join(", ", missing));
        }
        lines.addAll(tables(set, saved.results(), ReadersSheet.of(set, saved.results()).grades(grades)));
        lines.add(String.format(Locale.ROOT, "All starts together: $%.4f", saved.spentUsd()));
        return lines;
    }

    /** Who hasn't been asked, and which programs and queries haven't run on the second month. */
    static List<String> missing(ExamSet set, List<Result> results) {
        List<String> missing = new ArrayList<>();
        for (ExamSet.Question question : set.questions()) {
            for (Version version : Version.values()) {
                List<Result> both = results.stream().filter(one -> one.id().equals(question.id()) && one.version() == version)
                        .toList();
                if (both.stream().noneMatch(one -> one.month() == 1)) {
                    missing.add(question.id() + " " + version);
                } else if (version != Version.PLAIN && both.size() == 1 && both.getFirst().outcome() == Outcome.ANSWER) {
                    missing.add(question.id() + " " + version + " in the second month");
                }
            }
        }
        return missing;
    }

    /** Nothing but the results and the grades goes into them. */
    static List<String> tables(ExamSet set, List<Result> results, Map<String, Grade> grades) {
        List<String> lines = new ArrayList<>(answers("All questions", set, results, grades));
        for (Kind kind : Kind.values()) {
            Set<String> ids = set.questions().stream().filter(one -> one.kind() == kind).map(ExamSet.Question::id)
                    .collect(Collectors.toSet());
            if (!ids.isEmpty()) {
                lines.addAll(answers(kind.title, set, results.stream().filter(one -> ids.contains(one.id())).toList(), grades));
            }
        }
        lines.addAll(costs(results));
        return lines;
    }

    private static List<String> answers(String title, ExamSet set, List<Result> results, Map<String, Grade> grades) {
        List<String> lines = new ArrayList<>(List.of("", title + ":", "",
                "| Version | right | wrong, and nothing says so | says that it can't | no answer | right in March, not in the "
                        + "second month |", "|---|---|---|---|---|---|"));
        for (Version version : Version.values()) {
            Function<Result, Grade> grade = one -> grades.get(ReadersSheet.idOf(set, one)); // null if there is no answer
            List<Result> march = of(results, version, 1);
            Set<String> right = march.stream().filter(one -> grade.apply(one) == Grade.RIGHT).map(Result::id)
                    .collect(Collectors.toSet());
            List<Result> second = of(results, version, 2).stream().filter(one -> right.contains(one.id())).toList();
            lines.add("| %s | %d | %d | %d | %d | %s |".formatted(version.title, right.size(),
                    march.stream().filter(one -> grade.apply(one) == Grade.WRONG).count(),
                    march.stream().filter(one -> grade.apply(one) == Grade.SAYS_IT_CANT).count(),
                    march.stream().filter(one -> one.outcome() == Outcome.NO_ANSWER).count(),
                    second.isEmpty() ? "-" : second.stream().filter(one -> grade.apply(one) != Grade.RIGHT).count() + " of "
                            + second.size()));
        }
        return lines;
    }

    /** Of the first month: nobody asks a model in the second. */
    private static List<String> costs(List<Result> results) {
        List<String> lines = new ArrayList<>(List.of("", "Per question:", "",
                "| Version | calls | seconds until the answer | of them the model's | tokens in | tokens out | $ |",
                "|---|---|---|---|---|---|---|"));
        for (Version version : Version.values()) {
            List<Cost> costs = of(results, version, 1).stream().map(Result::cost).toList();
            lines.add(String.format(Locale.ROOT, "| %s | %.1f | %.1f | %.1f | %.0f | %.0f | %.6f |", version.title,
                    mean(costs, Cost::calls), mean(costs, Cost::seconds), mean(costs, Cost::modelSeconds),
                    mean(costs, Cost::inputTokens), mean(costs, Cost::outputTokens), mean(costs, Cost::usd)));
        }
        return lines;
    }

    private static List<Result> of(List<Result> results, Version version, int month) {
        return results.stream().filter(one -> one.version() == version && one.month() == month).toList();
    }

    private static double mean(List<Cost> costs, ToDoubleFunction<Cost> what) {
        return costs.stream().mapToDouble(what).average().orElse(0);
    }
}
