package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Call;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Place;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * What one version did over all questions: the numbers of its line in the table.
 *
 * @param of      how many questions
 * @param counted how many sources code has counted, over all questions; only where code counts
 * @param misread how many of them say something else, or didn't find it out
 * @param cost    for one question, on average
 */
record Score(int of, Map<Grade, Integer> grades, int counted, int misread, Cost cost) {

    /** The versions, as they are told apart. One prompt is there twice, for one reply. */
    enum Line {
        PLAIN_AGENT("One agent, plain", Who.PLAIN_AGENT),
        CAREFUL_AGENT("One careful agent", Who.CAREFUL_AGENT),
        ONE_PROMPT("One prompt, a row a page", Who.ONE_PROMPT),
        ADDED_UP_BY_CODE("The same rows, code adds up", Who.ONE_PROMPT),
        THIS_MODULE("This module", Who.MODULE);

        final String words;
        final Who who;

        Line(String words, Who who) {
            this.words = words;
            this.who = who;
        }
    }

    /** One question, one version: its grade, and what was graded. */
    record Graded(ExamQuestion question, Line line, Result result, String says, int sources, Grade grade) { }

    record Cost(double calls, double read, double written, double modelSeconds, double waitedSeconds, double usd) { }

    int count(Grade grade) {
        return grades.getOrDefault(grade, 0);
    }

    int right() {
        return count(Grade.RIGHT);
    }

    int silent() {
        return count(Grade.WRONG_AND_SILENT);
    }

    int falselyDisagree() {
        return count(Grade.SAYS_THEY_DISAGREE);
    }

    /** What says nothing about the version: our limits, and a model that gave no answer. */
    int notCounted() {
        return count(Grade.STOPPED_BY_US) + count(Grade.NO_ANSWER);
    }

    /** @throws IllegalStateException unless every question has exactly one result from everybody */
    static List<Graded> grade(List<ExamQuestion> questions, ResultsFile file) {
        List<Graded> all = new ArrayList<>();
        for (Line line : Line.values()) {
            for (ExamQuestion question : questions) {
                Result result = file.get(question.id(), line.who);
                boolean byCode = line == Line.ADDED_UP_BY_CODE && result.stop() == null;
                String says = byCode ? result.codeSays().says() : result.says();
                int sources = byCode ? result.codeSays().sources() : result.sources();
                all.add(new Graded(question, line, result, says, sources,
                        Grade.of(question.key(), result.stop(), says, sources)));
            }
        }
        return all;
    }

    static Map<Line, Score> of(List<Graded> all) {
        Map<Line, Score> scores = new EnumMap<>(Line.class);
        for (Line line : Line.values()) {
            List<Graded> its = all.stream().filter(one -> one.line() == line).toList();
            Map<Grade, Integer> grades = new EnumMap<>(Grade.class);
            its.forEach(one -> grades.merge(one.grade(), 1, Integer::sum));
            scores.put(line, new Score(its.size(), grades, its.stream().mapToInt(one -> counted(one).size()).sum(),
                    its.stream().mapToInt(one -> misread(one).size()).sum(), cost(its)));
        }
        return scores;
    }

    /** Only where code counts. */
    static List<Place> counted(Graded one) {
        return one.line() == Line.ADDED_UP_BY_CODE || one.line() == Line.THIS_MODULE ? one.result().counted() : List.of();
    }

    static List<Place> misread(Graded one) {
        return counted(one).stream().filter(place -> one.question().key().isMisread(place.url(), place.answer())).toList();
    }

    /** A call that failed is in none of these: {@link ExamTable} says how many there were. */
    private static Cost cost(List<Graded> its) {
        List<Call> answered = its.stream().flatMap(one -> one.result().calls().stream()).filter(call -> call.finish() != null)
                .toList();
        ToDoubleFunction<ToDoubleFunction<Call>> average =
                what -> answered.stream().mapToDouble(what).sum() / its.size();
        return new Cost(average.applyAsDouble(call -> 1), average.applyAsDouble(Call::tokensRead),
                average.applyAsDouble(Call::tokensWritten), average.applyAsDouble(call -> call.ms() / 1000.0),
                its.stream().mapToLong(one -> one.result().waited()).sum() / 1000.0 / its.size(),
                average.applyAsDouble(Call::usd));
    }
}
