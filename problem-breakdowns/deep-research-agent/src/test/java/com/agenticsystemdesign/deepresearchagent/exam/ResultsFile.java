package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/** The exam's results: the setup in the first line, then one result a line, each written as soon as it is there. */
final class ResultsFile {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final Path file;
    private final Setup setup;
    private final List<Result> results = new ArrayList<>();

    private ResultsFile(Path file, Setup setup, List<Result> results) {
        this.file = file;
        this.setup = setup;
        this.results.addAll(results);
    }

    static ResultsFile read(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file);
        return new ResultsFile(file, JSON.readValue(lines.getFirst(), Setup.class),
                lines.stream().skip(1).map(line -> JSON.readValue(line, Result.class)).toList());
    }

    /** Begins it, or carries on with what is there. */
    static ResultsFile open(Path file, Setup setup) throws IOException {
        Files.createDirectories(file.getParent());
        try (FileChannel there = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            byte[] saved = Files.readAllBytes(file);
            int whole = saved.length;
            while (whole > 0 && saved[whole - 1] != '\n') { // a stop can leave half a line, or half a letter
                whole--;
            }
            there.truncate(whole);
        }
        if (Files.size(file) == 0) {
            Files.writeString(file, JSON.writeValueAsString(setup) + "\n");
        }
        ResultsFile results = read(file);
        if (!results.setup.isTheSameAs(setup)) {
            throw new IllegalStateException(file.getFileName() + " was made by other code, webs, keys or settings, or by another "
                    + "model: move it away, and nothing is mixed");
        }
        return results;
    }

    /** The same results, without anybody else's. */
    ResultsFile only(List<Who> some) {
        return new ResultsFile(file, setup, results.stream().filter(one -> some.contains(one.who())).toList());
    }

    /** Who is in it: everybody who is asked on this model, or if it is asked in parts, who has an answer already. */
    List<Who> asked() {
        Sitting sitting = setup.sitting();
        return sitting.asked().stream().filter(who -> !sitting.inParts() || results.stream().anyMatch(one -> one.who() == who)).toList();
    }

    boolean has(String of, Who who) {
        return results.stream().anyMatch(one -> one.of().equals(of) && one.who() == who);
    }

    /** @throws IllegalStateException unless there is exactly one */
    Result get(String of, Who who) {
        List<Result> all = results.stream().filter(one -> one.of().equals(of) && one.who() == who).toList();
        if (all.size() != 1) {
            throw new IllegalStateException("%s has %d results for %s: %s".formatted(who, all.size(), of, all.isEmpty()
                    ? "start the exam again, it carries on" : "one of them doesn't belong here"));
        }
        return all.getFirst();
    }

    void add(Result result) throws IOException {
        Files.writeString(file, JSON.writeValueAsString(result) + "\n", StandardOpenOption.APPEND);
        results.add(result);
    }

    Setup setup() {
        return setup;
    }

    List<Result> results() {
        return List.copyOf(results);
    }
}
