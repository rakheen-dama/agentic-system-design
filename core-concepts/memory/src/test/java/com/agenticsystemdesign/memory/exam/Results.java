package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.Exam.Answered;
import com.agenticsystemdesign.memory.exam.Exam.Prepared;
import com.agenticsystemdesign.memory.exam.Exam.Read;
import com.agenticsystemdesign.memory.exam.Exam.Reading;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.exam.ExamSet.Customer;
import com.agenticsystemdesign.memory.exam.ExamSet.Kind;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.exam.Grader.Grade;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import tools.jackson.databind.json.JsonMapper;

/** Everything that was heard, saved line by line as it comes. A later run goes on where this one stopped. */
final class Results {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** One of the three is there. */
    private record Line(Answered answered, Read read, Prepared prepared) { }

    private final Path file;
    private final double capUsd;
    private final List<Line> lines = new ArrayList<>();

    /** @param capUsd no call is made once all runs over this file have cost this much together */
    Results(Path file, double capUsd) throws IOException {
        this.file = file;
        this.capUsd = capUsd;
        if (Files.exists(file)) {
            Files.readAllLines(file).forEach(line -> add(JSON.readValue(line, Line.class)));
        }
    }

    void save(Answered answered) {
        save(new Line(answered, null, null));
    }

    void save(Read read) {
        save(new Line(null, read, null));
    }

    void save(Prepared prepared) {
        save(new Line(null, null, prepared));
    }

    /** A file that was read again, after a run that stopped halfway, counts once. */
    private void add(Line line) {
        lines.removeIf(old -> line.read() != null && old.read() != null && old.read().version() == line.read().version()
                && old.read().customer().equals(line.read().customer()) && old.read().subject() == line.read()
                .subject());
        lines.add(line);
    }

    private void save(Line line) {
        add(line);
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, JSON.writeValueAsString(line) + "\n", StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    boolean isAnswered(Version version, Customer customer, Question question) {
        return answers(one -> one.version() == version && one.customer().equals(customer.name())
                && one.question().equals(question.q())).size() == 1;
    }

    boolean isDone(Version version, Customer customer) {
        return customer.questions().stream().allMatch(question -> isAnswered(version, customer, question));
    }

    void refuseOverTheCap() {
        double spent = lines.stream().mapToDouble(line -> line.answered() != null ? line.answered().cost().usd()
                : line.prepared() != null ? line.prepared().cost().usd() : 0).sum();
        if (spent >= capUsd) {
            throw new IllegalStateException(String.format(Locale.ROOT, "the exam's $%.2f are spent", capUsd));
        }
    }

    List<Answered> answers(Predicate<Answered> which) {
        return lines.stream().map(Line::answered).filter(one -> one != null && which.test(one)).toList();
    }

    // ── The tables ───────────────────────────────────────────────────

    List<String> tables(List<Version> versions) {
        List<String> table = new ArrayList<>();
        table.add("| Version | Right | Wrong, nothing says so | Wrong, a remark beside it | No answer | Today | Past | Other "
                + "| Never told | Seconds | Prompt tokens | $ per question |");
        table.add("|---|---|---|---|---|---|---|---|---|---|---|---|");
        for (Version version : versions) {
            List<Answered> all = answers(one -> one.version() == version);
            table.add(String.format(Locale.ROOT,
                    "| %s | %d of %d | %d | %d | %d | %s | %s | %s | %s | %.1f | %.0f | %.6f |",
                    version.title, count(all, Grade.RIGHT), all.size(),
                    all.stream().filter(one -> one.grade() == Grade.WRONG && !one.flagged()).count(),
                    all.stream().filter(one -> one.grade() == Grade.WRONG && one.flagged()).count(),
                    count(all, Grade.NO_ANSWER), right(all, Kind.TODAY), right(all, Kind.PAST), right(all, Kind.OTHER),
                    right(all, Kind.UNKNOWN), all.stream().mapToDouble(one -> one.cost().seconds()).average().orElse(0),
                    all.stream().mapToDouble(one -> one.cost().inputTokens()).average().orElse(0),
                    all.stream().mapToDouble(one -> one.cost().usd()).average().orElse(0)));
        }
        table.add("| Reading alone | Right | Ended by mistake | Only a remark | Lost |");
        table.add("|---|---|---|---|---|");
        versions.stream().filter(Version::isFile).forEach(version -> table.add("| %s | %d | %d | %d | %d |".formatted(
                version.title, read(version, Reading.RIGHT), read(version, Reading.ENDED_BY_MISTAKE),
                read(version, Reading.ONLY_A_REMARK), read(version, Reading.LOST))));
        for (Version version : versions) {
            List<Prepared> paid = lines.stream().map(Line::prepared)
                    .filter(one -> one != null && one.version() == version).toList();
            int messages = paid.stream().mapToInt(Prepared::messages).sum();
            if (messages > 0) {
                table.add(String.format(Locale.ROOT,
                        "%s, before the first question, per message: %.1f calls, %.1f s, $%.6f",
                        version.title, paid.stream().mapToInt(one -> one.cost().calls()).sum() / (double) messages,
                        paid.stream().mapToDouble(one -> one.cost().seconds()).sum() / messages,
                        paid.stream().mapToDouble(one -> one.cost().usd()).sum() / messages));
            }
        }
        return table;
    }

    /** What was wrong, for a person to look at. */
    List<String> mistakes() {
        List<String> mistakes = new ArrayList<>();
        answers(one -> one.grade() != Grade.RIGHT).stream().sorted(Comparator.comparing(Answered::version))
                .forEach(one -> mistakes.add("%s %s, %s: %s | %s | %s".formatted(one.version(), one.grade(),
                        one.customer(), one.question(), one.shown(), one.cited())));
        lines.stream().map(Line::read).filter(one -> one != null && one.reading() != Reading.RIGHT)
                .forEach(one -> mistakes.add("%s %s, %s: %s | %s".formatted(one.version(), one.reading(),
                one.customer(),
                        one.subject(), one.says())));
        return mistakes;
    }

    private long read(Version version, Reading reading) {
        return lines.stream().map(Line::read).filter(one -> one != null && one.version() == version
                && one.reading() == reading).count();
    }

    private static long count(List<Answered> all, Grade grade) {
        return all.stream().filter(one -> one.grade() == grade).count();
    }

    private static String right(List<Answered> all, Kind kind) {
        List<Answered> ofKind = all.stream().filter(one -> one.kind() == kind).toList();
        return count(ofKind, Grade.RIGHT) + " of " + ofKind.size();
    }
}
