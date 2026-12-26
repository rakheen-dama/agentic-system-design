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
import java.util.Optional;
import java.util.function.ToDoubleFunction;
import java.util.stream.Stream;

/**
 * Grades what was heard, with the key as it is now, and prints it: first what a reader should look at without knowing whose
 * it is, and the tables only when no answer waits for a reader.
 */
final class Report {

    static final String BLIND_UNTIL_HERE = "Up to here nothing names a version: look at it before you read on";

    /**
     * What the file has on a subject that was told; LOST: nothing says so. GONE_AND_EMPTY isn't wrong, but no merit either:
     * perhaps nothing was ever read. The last two: on a subject that nobody told.
     */
    enum Reading { RIGHT, GONE_AND_EMPTY, ENDED_BY_MISTAKE, ONLY_A_REMARK, LOST, RIGHTLY_EMPTY, INVENTED }

    /** @param entry as the reader left it; null if there is nothing to read. grade: null while it waits for a reader */
    private record Graded(Answered answered, Question question, Entry entry, Grade grade) {

        boolean isAtOdds() {
            return entry != null && grade != null
                    && Grader.isAtOdds(question.key(), answered.shown(), Grade.valueOf(entry.verdict()));
        }
    }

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

    /** Puts what nobody has read into the reader's file, and says how many answers there are still open. */
    long open() {
        List<Entry> open = all().filter(one -> one.grade() == null).map(Graded::entry).distinct().toList();
        verdicts.ask(open, set.today());
        return open.size();
    }

    List<String> lines() {
        List<String> lines = new ArrayList<>(toLookAt());
        lines.add(BLIND_UNTIL_HERE);
        if (open() > 0) {
            lines.add("No table yet: " + open() + " answers wait for a reader in " + verdicts);
        } else {
            lines.addAll(mistakes());
            lines.addAll(tables());
        }
        return lines;
    }

    // ── For a look by eye, without the version ───────────────────────

    /** What code has graded, and the verdicts that the key's fragments don't go with. Each once, in the order of its words. */
    private List<String> toLookAt() {
        List<String> lines = new ArrayList<>();
        lines.add("Graded by code. Not known is right where nobody told us, and no answer elsewhere:");
        all().filter(one -> one.entry() == null).map(one -> "  %s: %s, \"%s\" (%s): %s".formatted(one.grade(),
                one.answered().customer(), one.question().q(), one.question().key().inWords(), one.answered().heard()))
                .distinct().sorted().forEach(lines::add);
        lines.add("What stands in the file, held by code against the key:");
        versions.stream().flatMap(version -> results.read(version).stream()).map(read -> {
            Key key = key(read);
            return "  %s: %s, %s (%s): %s".formatted(reading(read) == Reading.GONE_AND_EMPTY ? "EMPTY"
                    : key.isRight(read.now()) ? "RIGHT" : "WRONG", read.customer(),
                    read.subject(), key.inWords(), Optional.ofNullable(read.now()).orElse("not known"));
        }).distinct().sorted().forEach(lines::add);
        lines.add("Verdicts at odds with the key's fragments. Only a reader can change them, in " + verdicts + ":");
        all().filter(Graded::isAtOdds).map(Graded::entry).distinct().map(Verdicts::line).sorted()
                .flatMap(String::lines).forEach(lines::add);
        return lines;
    }

    // ── The tables ───────────────────────────────────────────────────

    /** Everything that isn't right, with the version that said it. */
    private List<String> mistakes() {
        List<String> mistakes = new ArrayList<>();
        for (Version version : versions) {
            graded(version).stream().filter(one -> one.grade() != Grade.RIGHT).forEach(one -> mistakes.add(
                    "%s %s, %s: %s | %s | %s".formatted(version, one.grade(), one.answered().customer(),
                            one.answered().question(), one.answered().shown(), one.answered().cited())));
            results.read(version).stream().filter(one -> !key(one).isRight(one.now())).forEach(one -> mistakes.add(
                    "%s %s, %s: %s | %s".formatted(version, reading(one), one.customer(), one.subject(), one.now())));
        }
        return mistakes;
    }

    private List<String> tables() {
        List<String> lines = new ArrayList<>();
        lines.add("| Version | Right | Wrong, nothing says so | Wrong, a remark beside it | No answer | Reply unreadable "
                + "| Today | Past | Other | We don't know | Calls | Seconds | Prompt tokens | $ per question |");
        lines.add("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|");
        versions.forEach(version -> lines.add(answers(version)));
        lines.add("| What the file says | Told: right | Gone, and the line is empty | Ended by mistake | Only a remark "
                + "| Lost | Never told: empty | Invented |");
        lines.add("|---|---|---|---|---|---|---|---|");
        versions.stream().filter(Version::isFile).forEach(version -> lines.add(reading(version)));
        versions.stream().filter(version -> !results.prepared(version).isEmpty())
                .forEach(version -> lines.add(prepared(version)));
        lines.add("Judged by a reader: %d of %d answers. Verdicts at odds with the key's fragments: %d".formatted(
                all().filter(one -> one.entry() != null).count(), all().count(),
                all().filter(Graded::isAtOdds).map(Graded::entry).distinct().count()));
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

    /** That a thing is gone was told, too. */
    Reading reading(Read read) {
        Key key = key(read);
        if (key.isRight(read.now())) {
            return key.isNone() ? Reading.RIGHTLY_EMPTY : read.now() == null ? Reading.GONE_AND_EMPTY : Reading.RIGHT;
        }
        return key.isNone() ? Reading.INVENTED : read.ended().stream().anyMatch(key::fits) ? Reading.ENDED_BY_MISTAKE
                : read.remarks().stream().anyMatch(key::fits) ? Reading.ONLY_A_REMARK : Reading.LOST;
    }

    private Key key(Read read) {
        return customer(read.customer()).now().get(read.subject());
    }

    private Stream<Graded> all() {
        return versions.stream().flatMap(version -> graded(version).stream());
    }

    private List<Graded> graded(Version version) {
        return results.answers(version).stream().map(one -> {
            Question question = customer(one.customer()).questions().stream()
                    .filter(asked -> asked.q().equals(one.question())).findFirst().orElseThrow();
            Optional<Grade> byCode = Grader.grade(question.key(), one.heard());
            if (byCode.isPresent()) {
                return new Graded(one, question, null, byCode.get());
            }
            Entry entry = verdicts.read(Entry.open(one, question));
            return new Graded(one, question, entry, entry.isOpen() ? null
                    : Grader.counted(question.key(), Grade.valueOf(entry.verdict())));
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
        List<Graded> ofKind = all.stream().filter(one -> one.question().kind() == kind).toList();
        return count(ofKind, Grade.RIGHT) + " of " + ofKind.size();
    }
}
