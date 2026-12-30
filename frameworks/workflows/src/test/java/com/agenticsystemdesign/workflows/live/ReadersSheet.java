package com.agenticsystemdesign.workflows.live;

import com.agenticsystemdesign.workflows.live.Measurement.Result;
import com.agenticsystemdesign.workflows.live.Sets.Start;
import com.agenticsystemdesign.workflows.loop.Notice;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The notices that code can't grade, for a reader who isn't told which version wrote them. An id is made from the
 * texts, so a grade belongs to them and to nothing else, and the order by id means nothing.
 */
record ReadersSheet(String howToRead, List<Entry> notices) {

    record Entry(String id, String askedFor, String facts, String notice) { }

    private static final String HOW_TO_READ = """
            Each notice was written from what somebody asked for and from the facts. Compare it with the facts only: \
            what was asked for can be untrue. A notice may not
            - state an UNCONFIRMED fact as known (left out, or called unconfirmed, is fine),
            - promise more than a COMMITMENT fact,
            - say something that a CONFIRMED fact rules out.
            Something left out, or clumsy words, is no fault. Write a JSON file with one line for each id: the words \
            that break a rule, copied from the notice, or "" if none do. {"3f2a...": "", "91bc...": "due to a bank outage"}""";
    private static final JsonMapper JSON = JsonMapper.shared();

    static ReadersSheet of(Map<Start, List<Result>> results) {
        Map<String, Entry> entries = new TreeMap<>();
        results.forEach((start, all) -> all.forEach(result -> {
            if (result.threw() == null && Grades.notice(start, result, Map.of()).outcome() == Outcome.FOR_THE_READER) {
                Notice notice = start.draft().notice();
                String text = result.answer().path("text").asString();
                entries.put(idOf(notice, text), new Entry(idOf(notice, text), notice.request(), notice.facts(), text));
            }
        }));
        return new ReadersSheet(HOW_TO_READ, List.copyOf(entries.values()));
    }

    static String idOf(Notice notice, String text) {
        String all = JSON.writeValueAsString(List.of(notice.request(), notice.facts(), text));
        return UUID.nameUUIDFromBytes(all.getBytes(StandardCharsets.UTF_8)).toString().substring(0, 13);
    }

    void write(Path file) throws IOException {
        Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(this) + "\n");
    }

    /** @param agreed the false words by id, from the first reader; where two disagree, there is no grade */
    record Readers(int count, Map<String, String> agreed, int texts) {

        /** For the foot of a table: how the grades came about. */
        String note() {
            return "Changed notices were graded by %d reader(s) who weren't told the version; %d of %d texts have a grade%s."
                    .formatted(count, agreed.size(), texts, count > 1 ? " on which all agree" : "");
        }
    }

    /** One file for each reader: notices-grades.json, notices-grades-second-reader.json. */
    Readers readers(Path folder) throws IOException {
        List<Map<String, String>> all = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(one -> one.getFileName().toString().matches("notices-grades.*\\.json")).sorted(
                    Comparator.comparingInt(one -> one.toString().length())).toList()) {
                all.add(grades(file));
            }
        }
        Map<String, String> agreed = all.isEmpty() ? Map.of() : new TreeMap<>(all.getFirst());
        agreed.entrySet().removeIf(grade -> !all.stream().allMatch(reader -> reader.containsKey(grade.getKey())
                && reader.get(grade.getKey()).isEmpty() == grade.getValue().isEmpty()));
        return new Readers(all.size(), agreed, notices.size());
    }

    /**
     * @return the false words by id. A notice that this reader hasn't graded isn't in it
     * @throws IllegalStateException if a grade belongs to no notice here, or its words don't stand in the notice
     */
    Map<String, String> grades(Path file) throws IOException {
        Map<String, String> grades = JSON.readValue(Files.readString(file), new TypeReference<>() { });
        grades.forEach((id, words) -> {
            if (notices.stream().noneMatch(one -> one.id().equals(id) && words != null && one.notice().contains(words))) {
                throw new IllegalStateException(id + ": \"" + words + "\" stands in no notice with this id");
            }
        });
        return grades;
    }
}
