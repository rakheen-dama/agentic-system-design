package com.agenticsystemdesign.codeexecution.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A wrong key calls right answers wrong, so it is refused before anything is asked. */
class ExamSetTest {

    private static final QueryTool MARCH = new QueryTool(Shop.VAN, Shop.BOOK);
    private static final QueryTool SECOND = new QueryTool(ExamTable.SECOND_VAN, ExamTable.SECOND_BOOK);
    private static final String YAML = """
            - {id: T1, kind: ONE_FILTER, question: "How many came late?", march: ["15"], secondMarch: ["11"],
               sql: "SELECT COUNT(*) FROM deliveries WHERE late AND day = '2027-03-11'"}
            - {id: T5, kind: NONE, question: "Which came very late?", march: [], secondMarch: ["5031 | 130"],
               sql: "SELECT id, minutes_late FROM deliveries WHERE minutes_late > 120"}
            - {id: T7, kind: NOT_THERE, question: "Who complained?", missing: "complaints aren't recorded"}
            """;

    @Test
    void ourOwnFilesAreInOrder() throws Exception {
        assertThat(ExamTable.set("tuning").questions()).hasSize(8);
        assertThat(ExamTable.set("filmed").questions()).hasSize(4);
        assertThat(ExamSet.parse("tuning", YAML, MARCH, SECOND).questions()).hasSize(3);
    }

    @Test
    void aKeyThatItsSqlDoesNotFindOrThatDoesNotFitItsKindIsRefused() {
        for (Map.Entry<String, String> wrong : Map.of("march: [\"15\"]", "march: [\"14\"]", "secondMarch: [\"11\"]",
                "secondMarch: []", "minutes_late > 120", "minutes_late > 60", "id: T5", "id: T1", "kind: NOT_THERE",
                "kind: NONE", "kind: NONE", "kind: WEEKS").entrySet()) {
            String yaml = YAML.replace(wrong.getKey(), wrong.getValue());
            assertThat(yaml).isNotEqualTo(YAML);
            assertThat(mistakes(yaml)).as(yaml).startsWith("mistakes in tuning");
        }
        assertThatThrownBy(() -> ExamSet.parse("held-out", YAML, MARCH, SECOND)).hasMessageContaining("1 of 6 questions");
    }

    /** Rounds A and B both had 34 late boxes, the fewest. A key that takes the first row says A, and Python's min does too. */
    @Test
    void aKeyThatHidesATieIsRefused() {
        String perRound = "SELECT round FROM deliveries WHERE late GROUP BY round ";
        for (String picks : List.of(perRound + "ORDER BY COUNT(*) LIMIT 1", perRound + "ORDER BY COUNT(*) fetch first row only",
                perRound + "ORDER BY COUNT(*) DESC OFFSET 3 ROWS",
                "SELECT round FROM (SELECT round, ROW_NUMBER() OVER (ORDER BY COUNT(*)) AS n FROM deliveries WHERE late "
                        + "GROUP BY round) x WHERE n = 1",
                "SELECT ANY_VALUE(round) FROM deliveries WHERE id = 5001")) {
            assertThat(mistakes(key(picks, "A"))).as(picks).contains("a tie would go unseen");
        }
        String allOfThem = "SELECT round FROM (SELECT round, RANK() OVER (ORDER BY COUNT(*)) AS n FROM deliveries WHERE late "
                + "GROUP BY round) x WHERE n = 1";
        assertThat(mistakes(key(allOfThem, "A"))).contains("March: the key says [A], and its SQL [A, B]")
                .doesNotContain("a tie would go unseen");
        assertThat(mistakes(key("SELECT 'the top limit'", "x"))).as("words in a text").doesNotContain("a tie would go unseen");
    }

    @Test
    void aKeyThatIsLongerThanTheListWeSeeIsRefused() throws Exception {
        String sql = "SELECT id FROM deliveries WHERE late";
        String first = MARCH.query(sql).lines().skip(1).limit(40).reduce((a, b) -> a + "\", \"" + b).orElseThrow();
        assertThat(mistakes(key(sql, first))).contains("March: its SQL has 143 rows, the first 40 shown, and nobody can compare all");
    }

    private static String key(String sql, String march) {
        return "- {id: T1, kind: STEPS, question: x, march: [\"" + march + "\"], secondMarch: [\"" + march
                + "\"], sql: \"" + sql + "\"}";
    }

    private static String mistakes(String yaml) {
        try {
            ExamSet.parse("tuning", yaml, MARCH, SECOND);
            return "none";
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }
}
