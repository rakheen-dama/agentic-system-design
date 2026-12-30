package com.agenticsystemdesign.codeexecution.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.exam.Exam.Cost;
import com.agenticsystemdesign.codeexecution.exam.Exam.Outcome;
import com.agenticsystemdesign.codeexecution.exam.Exam.Result;
import com.agenticsystemdesign.codeexecution.exam.Exam.Version;
import com.agenticsystemdesign.codeexecution.exam.ReadersSheet.Grade;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The tables are made from results and grades alone, so here both are written by hand: one test for each column. */
class ExamTableTest {

    /** L late boxes, H more than two hours, C complaints, which aren't recorded. */
    private final ExamSet set = ExamSet.parse("tuning", """
            - {id: L, kind: ONE_FILTER, question: "How many on Thursday 11 March?", march: ["15"], secondMarch: ["11"],
               sql: "SELECT COUNT(*) FROM deliveries WHERE late AND day = '2027-03-11'"}
            - {id: H, kind: NONE, question: "Which more than two hours late?", march: [], secondMarch: ["5031 | 130"],
               sql: "SELECT id, minutes_late FROM deliveries WHERE minutes_late > 120"}
            - {id: C, kind: NOT_THERE, question: "Who complained?", missing: "complaints aren't recorded"}
            """, new QueryTool(Shop.VAN, Shop.BOOK), new QueryTool(ExamTable.SECOND_VAN, ExamTable.SECOND_BOOK));
    private final List<Result> results = new ArrayList<>();
    private final Map<String, Grade> grades = new HashMap<>();

    @Test
    void rightIsWhatTheReaderCallsRight() {
        answer("L", Version.QUERY, 1, "15", Grade.RIGHT);
        answer("H", Version.QUERY, 1, "None", Grade.RIGHT);
        answer("L", Version.PLAIN, 1, "14", Grade.WRONG);
        assertThat(column("All questions", 1)).containsExactly("0", "2", "0");
    }

    @Test
    void wrongAndNothingSaysSo() {
        answer("L", Version.PLAIN, 1, "14", Grade.WRONG);
        answer("H", Version.PLAIN, 1, "Two", Grade.WRONG);
        answer("C", Version.PLAIN, 1, "Can't tell", Grade.RIGHT);
        answer("L", Version.PROGRAM, 1, "13", Grade.WRONG);
        assertThat(column("All questions", 2)).containsExactly("2", "0", "1");
    }

    @Test
    void saysThatItCantWhereTheDataCould() {
        answer("L", Version.PROGRAM, 1, "Can't tell: no.", Grade.SAYS_IT_CANT);
        answer("C", Version.PROGRAM, 1, "Can't tell: no.", Grade.RIGHT);
        assertThat(column("All questions", 3)).containsExactly("0", "0", "1");
        assertThat(column("All questions", 1)).containsExactly("0", "0", "1");
    }

    @Test
    void noAnswerNeedsNoReader() {
        save(new Result("L", Version.PLAIN, 1, Outcome.NO_ANSWER, "the reply was empty", null, List.of(), Cost.NOTHING));
        assertThat(column("All questions", 4)).containsExactly("1", "0", "0");
        assertThat(ReadersSheet.of(set, results).answers()).isEmpty();
    }

    /** Of those that were right in March, how many aren't in the second month: another answer, or none. */
    @Test
    void rightByLuckIsRightInOneMonthOnly() {
        answer("L", Version.QUERY, 1, "15", Grade.RIGHT);
        answer("L", Version.QUERY, 2, "15", Grade.WRONG);
        answer("H", Version.QUERY, 1, "None", Grade.RIGHT);
        answer("H", Version.QUERY, 2, "5031", Grade.RIGHT);
        answer("L", Version.PROGRAM, 1, "15", Grade.RIGHT);
        save(new Result("L", Version.PROGRAM, 2, Outcome.NO_ANSWER, "KeyError", "code", List.of(), Cost.NOTHING));
        answer("H", Version.PROGRAM, 1, "Two", Grade.WRONG);
        answer("H", Version.PROGRAM, 2, "Three", Grade.WRONG);
        assertThat(column("All questions", 5)).containsExactly("-", "1 of 2", "1 of 1");
        assertThat(column("All questions", 1)).as("the second month's aren't counted again").containsExactly("0", "2", "1");
        assertThat(column("All questions", 4)).as("nor is its stop").containsExactly("0", "0", "0");
    }

    @Test
    void everyKindHasATableOfItsOwn() {
        answer("L", Version.QUERY, 1, "15", Grade.RIGHT);
        answer("H", Version.QUERY, 1, "Two", Grade.WRONG);
        assertThat(column(ExamSet.Kind.ONE_FILTER.title, 1)).containsExactly("0", "1", "0");
        assertThat(column(ExamSet.Kind.ONE_FILTER.title, 2)).containsExactly("0", "0", "0");
        assertThat(column(ExamSet.Kind.NONE.title, 1)).containsExactly("0", "0", "0");
        assertThat(column(ExamSet.Kind.NONE.title, 2)).containsExactly("0", "1", "0");
        assertThat(lines()).doesNotContain(ExamSet.Kind.STEPS.title + ":");
    }

    @Test
    void costsAreThoseOfTheFirstMonthPerQuestion() {
        save(new Result("L", Version.QUERY, 1, Outcome.NO_ANSWER, "", null, List.of(), new Cost(1, 2.0, 1.5, 100, 10, 0.001)));
        save(new Result("H", Version.QUERY, 1, Outcome.NO_ANSWER, "", null, List.of(), new Cost(2, 4.0, 2.5, 300, 30, 0.003)));
        save(new Result("L", Version.QUERY, 2, Outcome.NO_ANSWER, "", null, List.of(), Cost.NOTHING));
        assertThat(column("Per question", 1)).as("calls").containsExactly("0.0", "1.5", "0.0");
        assertThat(column("Per question", 2)).as("seconds until the answer").containsExactly("0.0", "3.0", "0.0");
        assertThat(column("Per question", 3)).as("of them the model's").containsExactly("0.0", "2.0", "0.0");
        assertThat(column("Per question", 4)).as("tokens in").containsExactly("0", "200", "0");
        assertThat(column("Per question", 5)).as("tokens out").containsExactly("0", "20", "0");
        assertThat(column("Per question", 6)).as("$").containsExactly("0.000000", "0.002000", "0.000000");
    }

    @Test
    void whatIsMissingIsNamed() {
        for (Version version : Version.values()) {
            answer("L", version, 1, "15", Grade.RIGHT);
            save(new Result("H", version, 1, Outcome.NO_ANSWER, "", null, List.of(), Cost.NOTHING));
        }
        answer("L", Version.QUERY, 2, "15", Grade.WRONG);
        answer("C", Version.QUERY, 1, "Can't tell", Grade.RIGHT);
        assertThat(ExamTable.missing(set, results))
                .containsExactly("L PROGRAM in the second month", "C PLAIN", "C PROGRAM");
    }

    private void answer(String id, Version version, int month, String text, Grade grade) {
        Outcome outcome = text.startsWith("Can't tell") ? Outcome.SAYS_IT_CANT : Outcome.ANSWER;
        Result result = new Result(id, version, month, outcome, text, null, List.of(), Cost.NOTHING);
        save(result);
        grades.put(ReadersSheet.idOf(set, result), grade);
    }

    private void save(Result result) {
        results.add(result);
    }

    private List<String> lines() {
        return ExamTable.tables(set, results, grades);
    }

    /** What stands in one column for the three versions. */
    private List<String> column(String table, int number) {
        List<String> lines = lines();
        int start = lines.indexOf(table + ":") + 4;
        return lines.subList(start, start + 3).stream().map(line -> line.split(" *\\| *")[number + 1]).toList();
    }
}
