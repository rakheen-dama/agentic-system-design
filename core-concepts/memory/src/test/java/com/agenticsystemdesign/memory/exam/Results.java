package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.Exam.Answered;
import com.agenticsystemdesign.memory.exam.Exam.Prepared;
import com.agenticsystemdesign.memory.exam.Exam.Read;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.exam.ExamSet.Customer;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.run.Run;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Everything that was heard, and everything it cost, saved line by line as it comes. A later start goes on where this one
 * stopped, with what is left of the same money. No grade is saved: they are worked out from the key when it is printed.
 */
final class Results {

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .changeDefaultPropertyInclusion(all -> all.withValueInclusion(JsonInclude.Include.NON_NULL)).build();

    /** Who sat the exam, and which one. @param asked what the answers depend on; keys: the whole key file */
    record Setup(String model, String settings, String asked, String keys, LocalDate day) { }

    /** Before a run its whole budget, after it what it cost. A run that never ended has cost all of it. */
    record Paid(String run, Double usd) { }

    /** One of the five is there. */
    private record Line(Setup setup, Paid paid, Answered answered, Read read, Prepared prepared) {

        boolean isWhole() {
            return Stream.of(setup, paid, answered, read, prepared).filter(Objects::nonNull).count() == 1
                    && (paid == null || paid.run() != null && paid.usd() != null && paid.usd() >= 0);
        }
    }

    private final Path file;
    private final double capUsd;
    private final List<Line> lines = new ArrayList<>();

    /**
     * @param capUsd what all starts over this file may cost together
     * @throws IllegalStateException if a line can't be read: then nobody knows what was spent, and nothing more is
     */
    Results(Path file, double capUsd) throws IOException {
        this.file = file;
        this.capUsd = capUsd;
        if (!Files.exists(file)) {
            return;
        }
        String text = Files.readString(file);
        String whole = text.substring(0, text.lastIndexOf('\n') + 1);
        for (String line : whole.split("\n")) {
            lines.add(parse(line));
        }
        if (lines.getFirst().setup() == null) {
            throw new IllegalStateException(file + " doesn't start with who sat the exam: no call is made");
        }
        if (!whole.equals(text)) { // a crash cut the last line off. A run without its end counts in full, so none is lost
            Files.writeString(file, whole);
        }
    }

    private Line parse(String line) {
        try {
            Line parsed = JSON.readValue(line, Line.class);
            if (parsed != null && parsed.isWhole()) {
                return parsed;
            }
        } catch (JacksonException e) {
            // said below
        }
        throw new IllegalStateException(file + ", line " + (lines.size() + 1)
                + " can't be read: what was spent isn't known, so no call is made");
    }

    /** @throws IllegalStateException if the lines so far were heard from another model, or about something else */
    void begin(Setup now) {
        if (lines.isEmpty()) {
            save(new Line(now, null, null, null, null));
        }
        Setup before = setup();
        if (!List.of(before.model(), before.settings(), before.asked())
                .equals(List.of(now.model(), now.settings(), now.asked()))) {
            throw new IllegalStateException("%s has the answers of %s, and this would be %s. Two exams don't mix"
                    .formatted(file, before, now));
        }
    }

    Setup setup() {
        return lines.getFirst().setup();
    }

    // ── Money ────────────────────────────────────────────────────────

    /** Before a run's first call. */
    void starts(Run run) {
        double budgetUsd = run.totals().budgetUsd();
        if (!(spentUsd() + budgetUsd <= capUsd)) {
            throw new IllegalStateException(String.format(Locale.ROOT, "the exam may cost $%.2f: $%.6f are spent, and the "
                    + "next run could take $%.2f", capUsd, spentUsd(), budgetUsd));
        }
        save(new Line(null, new Paid(run.id(), budgetUsd), null, null, null));
    }

    void ends(Run run) {
        save(new Line(null, new Paid(run.id(), run.totals().costUsd()), null, null, null));
    }

    double spentUsd() {
        Map<String, Double> runs = new LinkedHashMap<>();
        all(Line::paid).forEach(paid -> runs.put(paid.run(), paid.usd()));
        return runs.values().stream().mapToDouble(usd -> usd).sum();
    }

    double capUsd() {
        return capUsd;
    }

    // ── What was heard ───────────────────────────────────────────────

    void save(Answered answered) {
        save(new Line(null, null, answered, null, null));
    }

    void save(Read read) {
        save(new Line(null, null, null, read, null));
    }

    void save(Prepared prepared) {
        save(new Line(null, null, null, null, prepared));
    }

    private void save(Line line) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, JSON.writeValueAsString(line) + "\n", StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        lines.add(line);
    }

    boolean isAnswered(Version version, Customer customer, Question question) {
        return answers(version).stream().anyMatch(one -> one.customer().equals(customer.name())
                && one.question().equals(question.q()));
    }

    boolean isDone(Version version, Customer customer) {
        return customer.questions().stream().allMatch(question -> isAnswered(version, customer, question));
    }

    List<Answered> answers(Version version) {
        return all(Line::answered).filter(one -> one.version() == version).toList();
    }

    List<Read> read(Version version) {
        return last(all(Line::read).filter(one -> one.version() == version), one -> one.customer() + one.subject());
    }

    List<Prepared> prepared(Version version) {
        return last(all(Line::prepared).filter(one -> one.version() == version), Prepared::customer);
    }

    private <T> Stream<T> all(Function<Line, T> which) {
        return lines.stream().map(which).filter(Objects::nonNull);
    }

    /** What was read again, after a start that stopped halfway, counts once. */
    private static <T> List<T> last(Stream<T> all, Function<T, String> what) {
        Map<String, T> last = new LinkedHashMap<>();
        all.forEach(one -> last.put(what.apply(one), one));
        return List.copyOf(last.values());
    }
}
