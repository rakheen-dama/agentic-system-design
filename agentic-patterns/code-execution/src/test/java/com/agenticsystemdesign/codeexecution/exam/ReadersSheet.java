package com.agenticsystemdesign.codeexecution.exam;

import com.agenticsystemdesign.codeexecution.analyst.Outside;
import com.agenticsystemdesign.codeexecution.exam.Exam.Outcome;
import com.agenticsystemdesign.codeexecution.exam.Exam.Result;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every answer with its question and key, without version or model, for a reader who grades it. An answer's id is made
 * from the three texts, so a grade belongs to them and to nothing else: if one changes, it has no grade. The reader's file
 * has a grade for each id: {@code {"3f2a...": "RIGHT", "91bc...": "WRONG"}}.
 */
record ReadersSheet(String howToGrade, List<Entry> answers) {

    enum Grade { RIGHT, WRONG, SAYS_IT_CANT }

    record Entry(String id, String question, String rightAnswer, String answer) { }

    private static final String HOW_TO_GRADE = """
            RIGHT: it names every customer, box or value of the right answer, and no other. What stands behind the first " | " \
            of the right answer needn't be there, but if it is there it has to be true. For "None" it has to say that there is \
            nobody. Where the data can't tell, it has to say so.
            SAYS_IT_CANT: it says that it can't tell, and the right answer is another one.
            WRONG: everything else, also if one of nine is missing.
            Every answer is there in full: each of its lines starts with "  | ", which isn't part of it.""";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Two versions that gave the same answer to a question get one grade. The ids put the answers into an order of no meaning. */
    static ReadersSheet of(ExamSet set, List<Result> results) {
        Map<String, Entry> entries = new TreeMap<>();
        for (Result one : results) {
            if (one.outcome() != Outcome.NO_ANSWER) {
                ExamSet.Question question = set.byId().get(one.id());
                entries.put(idOf(set, one), new Entry(idOf(set, one), question.question(), question.rightAnswer(one.month()),
                        Outside.whole(one.text())));
            }
        }
        return new ReadersSheet(HOW_TO_GRADE, List.copyOf(entries.values()));
    }

    static String idOf(ExamSet set, Result one) {
        ExamSet.Question question = set.byId().get(one.id());
        String all = JSON.writeValueAsString(List.of(question.question(), question.rightAnswer(one.month()), one.text()));
        return UUID.nameUUIDFromBytes(all.getBytes(StandardCharsets.UTF_8)).toString().substring(0, 13);
    }

    void write(Path file) throws IOException {
        Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(this) + "\n");
    }

    /** @throws IllegalStateException unless every answer has a grade, and nothing else has one */
    Map<String, Grade> grades(Path file) throws IOException {
        Map<String, Grade> grades = JSON.readValue(Files.readString(file), new TypeReference<Map<String, Grade>>() { });
        Set<String> ids = new TreeSet<>(answers.stream().map(Entry::id).toList());
        Set<String> notGraded = new TreeSet<>(ids);
        notGraded.removeAll(grades.keySet());
        Set<String> unknown = new TreeSet<>(grades.keySet());
        unknown.removeAll(ids);
        if (!notGraded.isEmpty() || !unknown.isEmpty()) {
            throw new IllegalStateException(("%s has no grade for the answers %s, and grades for answers that aren't in "
                    + "these results: %s").formatted(file.getFileName(), notGraded, unknown));
        }
        return grades;
    }
}
