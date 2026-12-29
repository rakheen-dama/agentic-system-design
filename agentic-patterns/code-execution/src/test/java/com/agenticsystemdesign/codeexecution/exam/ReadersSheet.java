package com.agenticsystemdesign.codeexecution.exam;

import com.agenticsystemdesign.codeexecution.analyst.Outside;
import com.agenticsystemdesign.codeexecution.exam.Exam.Outcome;
import com.agenticsystemdesign.codeexecution.exam.Exam.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every answer with its question and key, in a drawn order and without version or model, for a reader who grades it. The
 * reader's file has a grade for each number: {@code {"1": "RIGHT", "2": "WRONG"}}.
 */
final class ReadersSheet {

    /** WRONG: and nothing in the answer says so. */
    enum Grade { RIGHT, WRONG, SAYS_IT_CANT }

    /** What the reader gets. A question that the data can't answer is answered rightly by whoever says so. */
    record Entry(int number, String question, String rightAnswer, String answer) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ExamSet set;
    private final List<Result> order;

    ReadersSheet(ExamSet set, Results results) {
        this.set = set;
        this.order = new ArrayList<>(results.results().stream().filter(one -> one.outcome() != Outcome.NO_ANSWER).toList());
        Collections.shuffle(order, new Random(results.setup().seed()));
    }

    List<Entry> entries() {
        Map<String, ExamSet.Question> questions = set.byId();
        List<Entry> entries = new ArrayList<>();
        for (Result one : order) {
            ExamSet.Question question = questions.get(one.id());
            entries.add(new Entry(entries.size() + 1, question.question(), question.rightAnswer(one.month()),
                    Outside.show(one.text())));
        }
        return entries;
    }

    void write(Path file) throws IOException {
        Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(entries()) + "\n");
    }

    /** @throws IllegalStateException unless every answer has a grade, and nothing else has one */
    Map<Result, Grade> grades(Path file) throws IOException {
        Map<Integer, Grade> given = new TreeMap<>(JSON.readValue(Files.readString(file), new TypeReference<Map<Integer, Grade>>() { }));
        Map<Result, Grade> grades = new LinkedHashMap<>();
        for (int i = 0; i < order.size(); i++) {
            Grade grade = given.remove(i + 1);
            if (grade == null) {
                throw new IllegalStateException(file + " has no grade for number " + (i + 1));
            }
            grades.put(order.get(i), grade);
        }
        if (!given.isEmpty()) {
            throw new IllegalStateException(file + " has grades for answers that don't exist: " + given.keySet());
        }
        return grades;
    }
}
