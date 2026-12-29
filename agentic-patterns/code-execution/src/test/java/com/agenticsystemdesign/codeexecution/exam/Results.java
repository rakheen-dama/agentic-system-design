package com.agenticsystemdesign.codeexecution.exam;

import com.agenticsystemdesign.codeexecution.exam.Exam.Result;
import com.agenticsystemdesign.codeexecution.exam.Exam.Version;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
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
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every result, and everything that was spent, saved line by line as it comes. A later start goes on with what is left of
 * the same money, and only with the same model, settings, code and key. No grade is in here: a reader gives them, who
 * sees neither the version nor the model.
 */
final class Results implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .changeDefaultPropertyInclusion(all -> all.withValueInclusion(JsonInclude.Include.NON_NULL)).build();

    /** @param seed of the order in which the questions are asked, and of the reader's sheet; it is drawn at the first start, and kept */
    record Setup(String model, String settings, String code, String key, long seed, LocalDate day) {

        boolean isTheSameAs(Setup other) {
            return List.of(model, settings, code, key).equals(List.of(other.model, other.settings, other.code, other.key));
        }
    }

    /** Before a run its whole budget, after it what it cost. A run that never ended has cost all of it. */
    record Paid(String run, Double usd) { }

    /** One of the three is there. */
    private record Line(Setup setup, Paid paid, Result result) {

        boolean isWhole() {
            return Stream.of(setup, paid, result).filter(Objects::nonNull).count() == 1
                    && (paid == null || paid.run() != null && paid.usd() != null && paid.usd() >= 0)
                    && (result == null || result.id() != null && result.version() != null && result.outcome() != null
                            && result.month() >= 1 && result.month() <= 2);
        }
    }

    private final Path file;
    private final double capUsd;
    private final FileChannel lock;
    private final List<Line> lines = new ArrayList<>();

    private Results(Path file, double capUsd, FileChannel lock) throws IOException {
        this.file = file;
        this.capUsd = capUsd;
        this.lock = lock;
        if (!Files.exists(file)) {
            return;
        }
        byte[] bytes = Files.readAllBytes(file); // a crash can cut the last line off, also inside a character
        int end = bytes.length;
        while (end > 0 && bytes[end - 1] != '\n') {
            end--;
        }
        String whole = new String(bytes, 0, end, StandardCharsets.UTF_8);
        int number = 0;
        for (String line : whole.isEmpty() ? new String[0] : whole.split("\n")) {
            lines.add(parse(++number, line));
        }
        if (!lines.isEmpty() && lines.getFirst().setup() == null || all(Line::setup).count() > 1) {
            throw new IllegalStateException(file + " doesn't start with who sat the exam: no call is made");
        }
        if (lock != null && end < bytes.length) { // if it was a run's end, that run counts in full
            try (FileChannel it = FileChannel.open(file, StandardOpenOption.WRITE)) {
                it.truncate(end);
            }
        }
    }

    /**
     * To go on with an exam. Two at a time on one file would mix.
     *
     * @param capUsd what all starts over this file may cost together
     * @throws IllegalStateException if a line can't be read: then nobody knows what was spent, and nothing more is
     */
    static Results open(Path file, double capUsd) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        FileChannel lock = FileChannel.open(Path.of(file + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (lock.tryLock() != null) {
                return new Results(file, capUsd, lock);
            }
        } catch (OverlappingFileLockException e) {
            // said below
        } catch (IOException | RuntimeException e) {
            try (lock) {
                throw e;
            }
        }
        lock.close();
        throw new IllegalStateException("another exam is writing to " + file);
    }

    /** To print the table. Nothing is written, and no model is needed. */
    static Results read(Path file) throws IOException {
        if (!Files.exists(file)) {
            throw new IllegalStateException("there are no results in " + file);
        }
        return new Results(file, 0, null);
    }

    @Override
    public void close() throws IOException {
        if (lock != null) {
            lock.close();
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

    /**
     * @return who sat the exam, with the seed of the first start
     * @throws IllegalStateException if the results so far come from another model, other settings, code or keys
     */
    Setup begin(Setup now) {
        if (lines.isEmpty()) {
            save(new Line(now, null, null));
        }
        if (!setup().isTheSameAs(now)) {
            throw new IllegalStateException(("%s has the results of %s, and this would be %s. Two exams don't mix. The "
                    + "tuning set's results can be deleted. Questions that were held out are asked only once: go on with the "
                    + "code that began").formatted(file, setup(), now));
        }
        return setup();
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
        save(new Line(null, new Paid(run.id(), budgetUsd), null));
    }

    void ends(Run run) {
        save(new Line(null, new Paid(run.id(), run.totals().costUsd()), null));
    }

    double spentUsd() {
        Map<String, Double> runs = new LinkedHashMap<>();
        all(Line::paid).forEach(paid -> runs.put(paid.run(), paid.usd()));
        return runs.values().stream().mapToDouble(usd -> usd).sum();
    }

    // ── Results ──────────────────────────────────────────────────────

    void save(Result result) {
        save(new Line(null, null, result));
    }

    boolean has(String id, Version version, int month) {
        return results().stream().anyMatch(one -> one.id().equals(id) && one.version() == version && one.month() == month);
    }

    List<Result> results() {
        return all(Line::result).toList();
    }

    private void save(Line line) {
        try {
            Files.writeString(file, JSON.writeValueAsString(line) + "\n", StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        lines.add(line);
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
        return UUID.nameUUIDFromBytes(all.toString().getBytes()).toString().substring(0, 13);
    }
}
