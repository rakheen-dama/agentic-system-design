package com.agenticsystemdesign.memory.exam;

import com.agenticsystemdesign.memory.exam.Exam.Answered;
import com.agenticsystemdesign.memory.exam.Exam.Prepared;
import com.agenticsystemdesign.memory.exam.Exam.Read;
import com.agenticsystemdesign.memory.exam.Exam.Version;
import com.agenticsystemdesign.memory.exam.ExamSet.Customer;
import com.agenticsystemdesign.memory.run.Run;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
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
 * Everything that was heard, and everything it cost, saved line by line as it comes. A later start goes on with what is
 * left of the same money. It does a customer again from the beginning unless everything about them was heard: read again,
 * a file can say something else. No grade is saved: they are worked out from the key when it is printed.
 */
final class Results {

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .changeDefaultPropertyInclusion(all -> all.withValueInclusion(JsonInclude.Include.NON_NULL)).build();

    /** Who sat the exam, and which one. @param asked what the answers depend on; keys: the whole key file */
    record Setup(String model, String settings, String asked, String keys, LocalDate day) { }

    /** Before a run its whole budget, after it what it cost. A run that never ended has cost all of it. */
    record Paid(String run, Double usd) { }

    /** One of the six is there. @param begins the customer who is read from here on: what was heard about them before is void */
    private record Line(Setup setup, Paid paid, String begins, Answered answered, Read read, Prepared prepared) {

        boolean isWhole() {
            return Stream.of(setup, paid, begins, answered, read, prepared).filter(Objects::nonNull).count() == 1
                    && (paid == null || paid.run() != null && paid.usd() != null && paid.usd() >= 0);
        }

        boolean isAbout(String customer) {
            return customer.equals(answered != null ? answered.customer() : read != null ? read.customer()
                    : prepared != null ? prepared.customer() : null);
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
        int number = 0;
        for (String line : whole.split("\n")) {
            add(parse(++number, line));
        }
        if (lines.getFirst().setup() == null) {
            throw new IllegalStateException(file + " doesn't start with who sat the exam: no call is made");
        }
        if (!whole.equals(text)) { // a crash cut the last line off. A run without its end counts in full, so none is lost
            Files.writeString(file, whole);
        }
    }

    private Line parse(int number, String line) {
        try {
            Line parsed = JSON.readValue(line, Line.class);
            if (parsed != null && parsed.isWhole()) {
                return parsed;
            }
        } catch (JacksonException e) {
            // said below
        }
        throw new IllegalStateException(file + ", line " + number
                + " can't be read: what was spent isn't known, so no call is made");
    }

    /** @throws IllegalStateException if the lines so far were heard from another model, or about something else */
    void begin(Setup now) {
        if (lines.isEmpty()) {
            save(new Line(now, null, null, null, null, null));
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
        save(new Line(null, new Paid(run.id(), budgetUsd), null, null, null, null));
    }

    void ends(Run run) {
        save(new Line(null, new Paid(run.id(), run.totals().costUsd()), null, null, null, null));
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

    /** Before a customer's first message. */
    void begins(Customer customer) {
        save(new Line(null, null, customer.name(), null, null, null));
    }

    void save(Answered answered) {
        save(new Line(null, null, null, answered, null, null));
    }

    void save(Read read) {
        save(new Line(null, null, null, null, read, null));
    }

    void save(Prepared prepared) {
        save(new Line(null, null, null, null, null, prepared));
    }

    private void save(Line line) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, JSON.writeValueAsString(line) + "\n", StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        add(line);
    }

    /** What was paid for stays paid. */
    private void add(Line line) {
        if (line.begins() != null) {
            lines.removeIf(before -> before.isAbout(line.begins()));
        }
        lines.add(line);
    }

    boolean isDone(List<Version> versions, Customer customer) {
        return versions.stream().allMatch(version -> answers(version).stream()
                .filter(one -> one.customer().equals(customer.name())).count() == customer.questions().size());
    }

    List<Answered> answers(Version version) {
        return all(Line::answered).filter(one -> one.version() == version).toList();
    }

    List<Read> read(Version version) {
        return all(Line::read).filter(one -> one.version() == version).toList();
    }

    List<Prepared> prepared(Version version) {
        return all(Line::prepared).filter(one -> one.version() == version).toList();
    }

    private <T> Stream<T> all(Function<Line, T> which) {
        return lines.stream().map(which).filter(Objects::nonNull);
    }

    /** Of every file in these folders: a prompt changed between two starts would mix two exams, and nobody would see it. */
    static String hashOf(Path... folders) throws IOException {
        List<String> all = new ArrayList<>();
        for (Path folder : folders) {
            try (Stream<Path> files = Files.walk(folder)) {
                for (Path one : files.filter(Files::isRegularFile).sorted().toList()) {
                    all.add(folder.relativize(one) + " " + Arrays.hashCode(Files.readAllBytes(one)));
                }
            }
        }
        return ExamSet.hash(all.toString());
    }
}
