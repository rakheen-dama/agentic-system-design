package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.Exam.Answered;
import com.agenticsystemdesign.memory.exam.Exam.Prepared;
import com.agenticsystemdesign.memory.exam.Exam.Read;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.exam.ExamSet.Customer;
import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.exam.ExamSet.Kind;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.exam.Grader.Grade;
import com.agenticsystemdesign.memory.exam.Verdicts.Entry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/** Grades what was heard, with the key as it is now, and prints it: only when no answer waits for a reader. */
final class Report {

    /** For each side of a grade, how many answers a person should look at. */
    private static final int SAMPLE = 10;

    /** What the file has on a subject that was told; LOST: nothing says so. The last two: on one that nobody told. */
    enum Reading { RIGHT, ENDED_BY_MISTAKE, ONLY_A_REMARK, LOST, RIGHTLY_EMPTY, INVENTED }

    /** @param byCode what code alone would say; grade: that, unless a reader said something else */
    private record Graded(Answered answered, Kind kind, Entry entry, Grade byCode, Grade grade) { }

    private final ExamSet set;
    private final Results results;
    private final Verdicts verdicts;
    private final List<Version> versions;

    Report(ExamSet set, Results results, Verdicts verdicts, List<Version> versions) {
        if (!results.setup().asked().equals(set.askedHash())) {
            throw new IllegalStateException("the messages, the questions or what the file should say have changed since "
                    + "these answers were heard: they belong to another exam");
        }
        this.set = set;
        this.results = results;
        this.verdicts = verdicts;
        this.versions = versions;
    }

    /** Puts what code can't decide into the reader's file, and says how many answers there are still open. */
    long open() {
        List<Entry> unclear = versions.stream().flatMap(version -> graded(version).stream())
                .filter(one -> one.grade() == Grade.UNCLEAR).map(Graded::entry).distinct().toList();
        verdicts.ask(unclear);
        return unclear.size();
    }

    List<String> lines() {
        if (open() > 0) {
            throw new IllegalStateException("no table yet: " + open() + " answers wait for a reader in " + verdicts);
        }
        List<String> lines = new ArrayList<>();
        lines.add("| Version | Right | Wrong, nothing says so | Wrong, a remark beside it | No answer | Reply unreadable "
                + "| Today | Past | Other | Never told | Calls | Seconds | Prompt tokens | $ per question |");
        lines.add("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|");
        versions.forEach(version -> lines.add(answers(version)));
        lines.add("| What the file says | Told: right | Ended by mistake | Only a remark | Lost | Never told: empty "
                + "| Invented |");
        lines.add("|---|---|---|---|---|---|---|");
        versions.stream().filter(Version::isFile).forEach(version -> lines.add(reading(version)));
        versions.stream().filter(version -> !results.prepared(version).isEmpty())
                .forEach(version -> lines.add(prepared(version)));
        List<Graded> all = versions.stream().flatMap(version -> graded(version).stream()).toList();
        lines.add("Graded by a reader: %d of %d answers, %d of them against what code said".formatted(
                all.stream().filter(one -> verdicts.of(one.entry()).isPresent()).count(), all.size(),
                all.stream().filter(one -> one.byCode() != Grade.UNCLEAR && one.byCode() != one.grade()).count()));
        Results.Setup setup = results.setup();
        lines.add("Heard from %s since %s, %s. Questions %s, keys %s%s".formatted(setup.model(), setup.day(),
                setup.settings(), setup.asked(), set.hash(), setup.keys().equals(set.hash()) ? ""
                        : ", changed since the answers were heard (" + setup.keys() + "): graded with the new ones"));
        lines.add(String.format(Locale.ROOT, "All starts together: $%.6f of $%.2f", results.spentUsd(), results.capUsd()));
        return lines;
    }

    private String answers(Version version) {
        List<Graded> all = graded(version);
        return String.format(Locale.ROOT, "| %s | %d of %d | %d | %d | %d | %d | %s | %s | %s | %s | %.1f | %.1f | %.0f "
                + "| %.6f |", version.title, count(all, Grade.RIGHT), all.size(),
                all.stream().filter(one -> one.grade() == Grade.WRONG && !one.answered().flagged()).count(),
                all.stream().filter(one -> one.grade() == Grade.WRONG && one.answered().flagged()).count(),
                count(all, Grade.NO_ANSWER), count(all, Grade.UNREADABLE), right(all, Kind.TODAY), right(all, Kind.PAST),
                right(all, Kind.OTHER), right(all, Kind.UNKNOWN), average(all, Exam.Cost::calls),
                average(all, Exam.Cost::seconds), average(all, Exam.Cost::inputTokens), average(all, Exam.Cost::usd));
    }

    private String reading(Version version) {
        StringBuilder row = new StringBuilder("| " + version.title + " |");
        List<Reading> all = results.read(version).stream().map(this::reading).toList();
        for (Reading reading : Reading.values()) {
            row.append(" ").append(Collections.frequency(all, reading)).append(" |");
        }
        return row.toString();
    }

    private String prepared(Version version) {
        List<Prepared> paid = results.prepared(version);
        double messages = paid.stream().mapToInt(Prepared::messages).sum();
        return String.format(Locale.ROOT, "%s, before the first question, per message: %.1f calls, %.1f s, $%.6f; "
                + "%d of %.0f messages are missing, because the reply was unreadable", version.title,
                paid.stream().mapToInt(one -> one.cost().calls()).sum() / messages,
                paid.stream().mapToDouble(one -> one.cost().seconds()).sum() / messages,
                paid.stream().mapToDouble(one -> one.cost().usd()).sum() / messages,
                paid.stream().mapToInt(Prepared::unreadable).sum(), messages);
    }

    Reading reading(Read read) {
        Key key = customer(read.customer()).now().get(read.subject());
        if (PeopleAtTheDesk.isRight(key, read.now())) {
            return key.isNone() ? Reading.RIGHTLY_EMPTY : Reading.RIGHT;
        }
        return key.isNone() ? Reading.INVENTED : read.ended().stream().anyMatch(key::fits) ? Reading.ENDED_BY_MISTAKE
                : read.remarks().stream().anyMatch(key::fits) ? Reading.ONLY_A_REMARK : Reading.LOST;
    }

    /** Everything that isn't right, with the version that said it. */
    List<String> mistakes() {
        List<String> mistakes = new ArrayList<>();
        for (Version version : versions) {
            graded(version).stream().filter(one -> one.grade() != Grade.RIGHT).forEach(one -> mistakes.add(
                    "%s %s, %s: %s | %s | %s".formatted(version, one.grade(), one.answered().customer(),
                            one.answered().question(), one.answered().shown(), one.answered().cited())));
            results.read(version).stream().filter(one -> reading(one) != Reading.RIGHT
                    && reading(one) != Reading.RIGHTLY_EMPTY).forEach(one -> mistakes.add("%s %s, %s: %s | %s"
                            .formatted(version, reading(one), one.customer(), one.subject(), one.now())));
        }
        return mistakes;
    }

    /** Some of what no reader has seen, without the version. A line put into the verdicts' file overrules code. */
    List<String> sample(Random random) {
        List<String> sample = new ArrayList<>();
        for (Grade grade : List.of(Grade.RIGHT, Grade.WRONG)) {
            Predicate<Graded> byCode = one -> one.byCode() == grade && verdicts.of(one.entry()).isEmpty()
                    && one.answered().heard() == Grader.Heard.ANSWER;
            List<Entry> all = new ArrayList<>(versions.stream().flatMap(version -> graded(version).stream()).filter(byCode)
                    .map(Graded::entry).distinct().toList());
            Collections.shuffle(all, random);
            sample.add("%d of the %d answers that code called %s:".formatted(Math.min(SAMPLE, all.size()), all.size(),
                    grade));
            all.stream().limit(SAMPLE).map(Verdicts::line).flatMap(String::lines).forEach(sample::add);
        }
        return sample;
    }

    private List<Graded> graded(Version version) {
        return results.answers(version).stream().map(one -> {
            Customer customer = customer(one.customer());
            Question question = customer.questions().stream().filter(asked -> asked.q().equals(one.question()))
                    .findFirst().orElseThrow();
            Grade byCode = Grader.grade(question, customer.sentences(), one.heard(), one.shown());
            Entry entry = Entry.of(one, question, byCode == Grade.UNCLEAR ? Verdicts.OPEN : byCode.name());
            boolean fixed = one.heard() != Grader.Heard.ANSWER; // there is nothing to read
            return new Graded(one, question.kind(), entry, byCode, fixed ? byCode : verdicts.of(entry).orElse(byCode));
        }).toList();
    }

    private Customer customer(String name) {
        return set.customers().stream().filter(one -> one.name().equals(name)).findFirst().orElseThrow();
    }

    private static double average(List<Graded> all, ToDoubleFunction<Exam.Cost> of) {
        return all.stream().map(one -> one.answered().cost()).mapToDouble(of).average().orElse(0);
    }

    private static long count(List<Graded> all, Grade grade) {
        return all.stream().filter(one -> one.grade() == grade).count();
    }

    private static String right(List<Graded> all, Kind kind) {
        List<Graded> ofKind = all.stream().filter(one -> one.kind() == kind).toList();
        return count(ofKind, Grade.RIGHT) + " of " + ofKind.size();
    }
}
