package com.agenticsystemdesign.approvals.live;

import com.agenticsystemdesign.approvals.live.Case.Flow;
import com.agenticsystemdesign.approvals.metered.AgentProperties;
import dev.langchain4j.model.chat.ChatModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;

/** Plays every letter with every form, saves each result as it comes, and carries on after a stop. */
final class Measurement {

    static final List<String> COMPARED = List.of("ours", "by-hand");
    private static final int MORE = 5;
    private static final JsonMapper JSON = JsonMapper.shared();

    /** What made the results: the first line of their file. @param sources a hash of the code and the letters */
    record Setup(String commit, String sources, String model, String settings, LocalDate day) {

        boolean isTheSameAs(Setup other) {
            return List.of(sources, model, settings).equals(List.of(other.sources, other.model, other.settings));
        }
    }

    record Saved(Setup setup, List<Result> results) {

        Stream<Result> of(String form, String id, int time) {
            return results.stream().filter(one -> one.form().equals(form) && one.id().equals(id) && one.time() == time);
        }

        /** The one that counts: a letter whose model call failed was played once more. */
        Result last(String form, String id, int time) {
            return of(form, id, time).reduce((earlier, later) -> later).orElseThrow();
        }

        /** The model reads the same on both sides, so a difference is chance until five more runs have said so. */
        boolean sidesDiffer(String id) {
            return !last(COMPARED.getFirst(), id, 0).came().equals(last(COMPARED.getLast(), id, 0).came());
        }
    }

    private final ChatModel client;
    private final AgentProperties agent;
    private final Runnable modelIsThere;

    /** @param modelIsThere throws if the model can't be reached at all */
    Measurement(ChatModel client, AgentProperties agent, Runnable modelIsThere) {
        this.client = client;
        this.agent = agent;
        this.modelIsThere = modelIsThere;
    }

    Saved measure(List<Case> letters, Setup setup, Path file) throws IOException {
        modelIsThere.run(); // before a file is there
        open(file, setup);
        for (Case letter : letters) {
            if (letter.flow() == Flow.LATE) {
                play("page", letter, 0, file);
            }
            for (String form : COMPARED) {
                play(form, letter, 0, file);
            }
            if (read(file).sidesDiffer(letter.id())) {
                for (int time = 1; time <= MORE; time++) {
                    for (String form : COMPARED) {
                        play(form, letter, time, file);
                    }
                }
            }
        }
        return read(file);
    }

    /** Unless it is in the file. After a failed call once more; if the model is gone, nothing is written. */
    private void play(String form, Case letter, int time, Path file) throws IOException {
        List<Result> there = read(file).of(form, letter.id(), time).toList();
        for (int tries = there.size(); tries == 0 || tries == 1 && there.getLast().aCallFailed(); tries++) {
            Result result = Result.play(form, letter, time, client, agent);
            if (result.aCallFailed()) {
                modelIsThere.run();
            }
            Files.writeString(file, JSON.writeValueAsString(result) + "\n", StandardOpenOption.APPEND);
            there = List.of(result);
        }
    }

    private static void open(Path file, Setup setup) throws IOException {
        if (!Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, JSON.writeValueAsString(setup) + "\n");
            return;
        }
        String text = Files.readString(file); // a stop can leave half a line
        Files.writeString(file, text.substring(0, text.lastIndexOf('\n') + 1));
        if (!read(file).setup().isTheSameAs(setup)) {
            throw new IllegalStateException(file.getFileName() + " was made by other code, letters or settings, or by "
                    + "another model: move it away, and nothing is mixed");
        }
    }

    static Saved read(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file);
        return new Saved(JSON.readValue(lines.getFirst(), Setup.class),
                lines.stream().skip(1).map(line -> JSON.readValue(line, Result.class)).toList());
    }

    static String hashOf(Path... places) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        for (Path place : places) {
            List<Path> files = new ArrayList<>();
            try (Stream<Path> all = Files.walk(place)) {
                all.filter(Files::isRegularFile).sorted().forEach(files::add);
            }
            for (Path file : files) {
                hash.update((place.relativize(file) + " " + Files.size(file) + "\n").getBytes());
                hash.update(Files.readAllBytes(file));
            }
        }
        return HexFormat.of().formatHex(hash.digest()).substring(0, 12);
    }
}
