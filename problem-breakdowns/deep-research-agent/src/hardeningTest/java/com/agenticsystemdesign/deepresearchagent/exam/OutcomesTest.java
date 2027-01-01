package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.exam.Score.Cost;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Each sentence of section 14 of the plan, on both sides of its edge. Nobody may have to think about it when the results are in. */
class OutcomesTest {

    /** "right silent disagree", and the rest of 24 is too careful. {@code calls}: 5 for the agent, 1 for a prompt, 15 for the module. */
    private static Map<Line, Score> scores(String careful, String onePrompt, String added, String module) {
        Map<Line, Score> scores = new EnumMap<>(Line.class);
        scores.put(Line.PLAIN_AGENT, score("7 9 0", 5));
        scores.put(Line.CAREFUL_AGENT, score(careful, 5.4));
        scores.put(Line.ONE_PROMPT, score(onePrompt, 1));
        scores.put(Line.ADDED_UP_BY_CODE, score(added, 1));
        scores.put(Line.THIS_MODULE, score(module, 14.6));
        return scores;
    }

    private static Score score(String numbers, double calls) {
        List<Integer> n = List.of(numbers.split(" ")).stream().map(Integer::valueOf).toList();
        Map<Grade, Integer> grades = new EnumMap<>(Map.of(Grade.RIGHT, n.get(0), Grade.WRONG_AND_SILENT, n.get(1),
                Grade.SAYS_THEY_DISAGREE, n.get(2), Grade.STOPPED_BY_US, n.size() > 3 ? n.get(3) : 0));
        grades.put(Grade.TOO_CAREFUL, 24 - n.stream().mapToInt(Integer::intValue).sum());
        return new Score(24, grades, 6, 40, 6, new Cost(calls, 1, 1, 1, 1));
    }

    private static List<String> small(String careful, String onePrompt, String added, String module) {
        return new Outcomes(scores(careful, onePrompt, added, module), false).sentences();
    }

    private static List<String> claude(String careful, String onePrompt, String added, String module) {
        return new Outcomes(scores(careful, onePrompt, added, module), true).sentences();
    }

    // ── On the small model ───────────────────────────────────────────

    @Test
    void moreThanFourSilentMistakesMeanThatItDoesNotSolveTheProblem() {
        assertThat(small("10 9 0", "10 9 0", "10 9 0", "12 5 0").getFirst()).startsWith("It doesn't solve the problem on this model: "
                + "wrong without a word 5 times in 24, and the best simple version (one prompt whose rows code adds up) 9 times;");
        assertThat(small("10 9 0", "10 9 0", "10 9 0", "12 4 0").getFirst()).startsWith("Wrong without a word 4 times in 24, the best "
                + "simple version (one prompt whose rows code adds up) 9 times;");
    }

    @Test
    void threeMakeADifferenceAndTwoDoNot() {
        assertThat(small("10 4 0", "10 5 0", "10 6 0", "10 1 0").getFirst()).startsWith("Wrong without a word 1 times in 24, the best "
                + "simple version (one careful agent) 4 times;");
        assertThat(small("10 3 0", "10 5 0", "10 6 0", "10 1 0").getFirst()).startsWith("No safer than a simple version: wrong without "
                + "a word 1 times in 24, against 3 (one careful agent);");
        assertThat(small("10 1 0", "10 5 0", "10 6 0", "10 4 0").getFirst()).startsWith("A simple version is safer: one careful agent "
                + "was wrong without a word 1 times in 24, against 4;");
        assertThat(small("10 2 0", "10 5 0", "10 6 0", "10 4 0").getFirst()).startsWith("No safer than a simple version");
    }

    @Test
    void theBestRivalHasTheFewestSilentMistakesAndOfThoseTheMostRight() {
        assertThat(best("9 4 0", "20 5 0", "20 5 0")).isEqualTo(Line.CAREFUL_AGENT);
        assertThat(best("9 4 0", "10 4 0", "9 4 0")).isEqualTo(Line.ONE_PROMPT);
        assertThat(best("9 4 0", "9 4 0", "9 4 0")).isEqualTo(Line.ADDED_UP_BY_CODE);
        assertThat(best("9 4 1", "9 4 0", "9 4 1")).as("the fewest false \"they disagree\"").isEqualTo(Line.ONE_PROMPT);
        assertThat(best("9 4 0", "9 4 0", "8 4 0")).as("one call rather than five").isEqualTo(Line.ONE_PROMPT);
    }

    private static Line best(String careful, String onePrompt, String added) {
        return new Outcomes(scores(careful, onePrompt, added, "10 1 0"), false).best();
    }

    /** Silent mistakes and false "they disagree" together: the rival has 4 and 2. */
    @Test
    void bothKindsOfMistakesAreAddedUpInTheSameSentence() {
        String rival = "; false \"they disagree\": %d, against 2 (one prompt whose rows code adds up)";
        assertThat(small("9 9 0", "9 9 0", "10 4 2", "10 0 3").getFirst()).as("three fewer").endsWith(rival.formatted(3) + ".");
        assertThat(small("9 9 0", "9 9 0", "10 4 2", "10 0 4").getFirst()).as("two fewer")
                .endsWith(rival.formatted(4) + ", and wrong as often in all.");
        assertThat(small("9 9 0", "9 9 0", "10 4 2", "10 0 8").getFirst()).as("two more")
                .endsWith(rival.formatted(8) + ", and wrong as often in all.");
        assertThat(small("9 9 0", "9 9 0", "10 4 2", "10 0 9").getFirst()).as("three more")
                .endsWith(rival.formatted(9) + ", and wrong more often in all.");
        assertThat(claude("9 9 0", "9 9 0", "10 4 2", "10 2 9").getFirst()).endsWith(rival.formatted(9) + ", and wrong more often in all.");
    }

    @Test
    void whoIsMoreOftenRightIsSaidFromThreeOn() {
        assertThat(small("13 9 0", "11 4 0", "10 4 0", "10 1 0").getFirst())
                .endsWith(", and less often right than one careful agent (10 against 13).");
        assertThat(small("14 1 0", "14 4 0", "14 4 0", "10 1 0").getFirst()).as("of those with as many, the better one")
                .endsWith(", and less often right than one careful agent (10 against 14).");
        assertThat(small("12 9 0", "11 4 0", "10 4 0", "10 1 0").getFirst()).doesNotContain("often right");
        assertThat(small("12 9 0", "11 4 0", "10 4 0", "15 1 0").getFirst()).endsWith(", and more often right (15 against 10, 11, 12).");
        assertThat(small("13 9 0", "11 4 0", "10 4 0", "15 1 0").getFirst()).doesNotContain("often right");
    }

    /** The safest of them is four behind in right answers, so it isn't called safer. Another one is, if it isn't behind. */
    @Test
    void safeIsNotSaidOfAVersionThatIsFarLessOftenRight() {
        String depends = "It depends on which mistake costs you more, this module's or that of one careful agent (right 10 against this "
                + "module's 14, silently wrong 0 against this module's 4)";
        assertThat(small("10 0 0", "14 3 0", "14 3 0", "14 4 0").getFirst()).startsWith(depends + ";").endsWith(".");
        assertThat(small("10 0 0", "12 1 0", "14 3 0", "14 4 0").getFirst()).startsWith("A simple version is safer: one prompt with a row "
                + "for each page was wrong without a word 1 times in 24, against 4;");
        assertThat(small("13 0 0", "13 1 0", "14 1 0", "14 4 0").getFirst()).as("of three, the best")
                .startsWith("A simple version is safer: one careful agent was");
        assertThat(small("12 0 0", "14 3 0", "14 3 0", "14 4 0").getFirst()).as("two behind is no difference")
                .startsWith("A simple version is safer: one careful agent");
        assertThat(small("15 4 0", "9 9 0", "9 9 0", "11 1 0").getFirst()).as("and the other way round: both numbers, and no such word")
                .startsWith("Wrong without a word 1 times in 24, the best simple version (one careful agent) 4 times;")
                .endsWith(", and less often right than one careful agent (11 against 15).").doesNotContain("safer", "better");
    }

    // ── On Claude ────────────────────────────────────────────────────

    @Test
    void withAStrongModelASimpleVersionThatDidBetterIsNamed() {
        assertThat(claude("18 2 0", "15 2 0", "15 2 0", "15 2 0").getFirst()).startsWith("With a strong model, don't: one careful agent "
                + "did better (right 18 against this module's 15, silently wrong 2 against this module's 2)");
        assertThat(claude("17 2 0", "15 2 0", "15 2 0", "15 2 0").getFirst()).startsWith("With a strong model, start with one careful "
                + "agent (right 17 against");
        assertThat(claude("18 2 0", "19 2 0", "20 2 0", "15 2 0").getFirst()).as("of three, the best")
                .startsWith("With a strong model, don't: one prompt whose rows code adds up did better");
        assertThat(claude("18 1 0", "19 2 0", "20 2 0", "15 2 0").getFirst()).as("and the best is the one that is wrong least")
                .startsWith("With a strong model, don't: one careful agent did better");
        assertThat(claude("10 9 0", "10 0 0", "10 9 0", "12 3 0").getFirst()).as("by its silent mistakes")
                .startsWith("With a strong model, don't: one prompt with a row for each page did better");
        assertThat(claude("10 9 0", "10 1 0", "10 9 0", "12 3 0").getFirst()).doesNotStartWith("With a strong model, don't");
        assertThat(claude("20 1 0", "18 0 0", "10 9 0", "15 3 0").getFirst()).as("of two, the best rival")
                .startsWith("With a strong model, don't: one prompt with a row for each page did better");
    }

    @Test
    void withAStrongModelItIsWorthItsCallsOnlyAgainstEverySimpleVersion() {
        assertThat(claude("12 4 0", "12 3 0", "12 5 0", "12 0 0").getFirst()).startsWith("Safer with a strong model, too, for 15 calls "
                + "instead of 1: wrong without a word 0 times in 24, the best simple version (one prompt with a row for each page) 3 times");
        assertThat(claude("12 2 0", "12 3 0", "12 5 0", "12 0 0").getFirst()).startsWith("With a strong model, start with one careful agent");
        assertThat(claude("12 2 0", "11 2 0", "10 2 0", "15 2 0").getFirst()).startsWith("Worth its 15 calls with a strong model, too: "
                + "right 12 against this module's 15;");
        assertThat(claude("13 2 0", "11 2 0", "10 2 0", "15 2 0").getFirst()).startsWith("With a strong model, start with");
        assertThat(claude("12 9 0", "11 9 0", "10 9 0", "15 2 0").getFirst()).as("safer comes first").startsWith("Safer");
    }

    /** Ahead by three in one thing and behind by three in the other. Who is called better then is a matter of taste, so nobody is. */
    @Test
    void betterAndSaferAreNotSaidIfEachIsAheadInOneThing() {
        String depends = "It depends on which mistake costs you more, this module's or that of ";
        for (String[] one : new String[][] {
                {"18 6 0", "9 9 0", "9 9 0", "15 0 0", "one careful agent (right 18 against this module's 15, silently wrong 6 against this"},
                {"12 0 0", "9 9 0", "9 9 0", "15 3 0", "one careful agent (right 12 against this module's 15, silently wrong 0 against this"},
                {"15 3 0", "14 3 0", "14 3 0", "12 0 0", "one careful agent (right 15 against this module's 12, silently wrong 3 against this"},
                {"18 5 0", "9 9 0", "19 6 0", "15 0 0", "one careful agent (right 18 against this module's 15, silently wrong 5 against this"},
                {"18 6 0", "9 9 0", "19 5 0", "15 0 0", "one prompt whose rows code adds up (right 19 against"}}) {
            assertThat(claude(one[0], one[1], one[2], one[3]).getFirst()).startsWith(depends + one[4])
                    .doesNotContain("better", "safer", "Safer", "don't", "Worth");
        }
        assertThat(claude("18 6 0", "18 1 0", "9 9 0", "15 0 0").getFirst()).as("another one did do better")
                .startsWith("With a strong model, don't: one prompt with a row for each page did better");
        assertThat(claude("18 2 0", "9 9 0", "9 9 0", "15 0 0").getFirst()).as("two more silent mistakes are no difference")
                .startsWith("With a strong model, don't: one careful agent did better");
        assertThat(claude("14 5 0", "9 9 0", "9 9 0", "12 0 0").getFirst()).as("two behind in right answers are none").startsWith("Safer");
    }

    // ── On both ──────────────────────────────────────────────────────

    @Test
    void asManyRightAsNotKnownToEverythingIsTooCareful() {
        assertThat(small("6 0 0", "7 1 0", "8 1 0", "5 0 0")).filteredOn(sentence -> sentence.contains("of no use"))
                .containsExactly("one careful agent: of no use: 6 of 24 right, and \"not known\" to everything gets 6.",
                        "this module: of no use: 5 of 24 right, and \"not known\" to everything gets 6.");
    }

    @Test
    void oneCallIsSaidToDoAsWellUnlessItIsThreeBehind() {
        String did = "One call, and the same rule in code, did as well as 15 calls: right 14 against this module's 16, silently wrong 3 "
                + "against this module's 1. \"Use it when\" begins with one prompt whose rows code adds up.";
        assertThat(small("9 9 0", "9 9 0", "14 3 0", "16 1 0")).contains(did);
        assertThat(claude("9 9 0", "9 9 0", "14 3 0", "16 1 0")).contains(did);
        for (String module : List.of("17 1 0", "16 0 0")) {
            assertThat(small("9 9 0", "9 9 0", "14 3 0", module)).as(module).noneMatch(sentence -> sentence.startsWith("One call"));
        }
        assertThat(claude("9 9 0", "9 9 0", "20 1 0", "10 9 0")).as("far more right, and far less silent").anyMatch(sentence ->
                sentence.startsWith("One call, and the same rule in code, did better than 15 calls: right 20"));
        assertThat(small("9 9 0", "9 9 0", "6 2 0", "7 1 0")).as("of no use itself").noneMatch(sentence -> sentence.startsWith("One call"));
    }

    @Test
    void misreadSourcesAreAlwaysSaid() {
        assertThat(small("9 9 0", "9 9 0", "14 3 0", "16 1 0")).last().isEqualTo("Misread, of the sources that code counts: this module "
                + "6 of 40, one prompt whose rows code adds up 6 of 40.");
    }

    /** What the plan says that these lines say about our own web. The small model's numbers, of 22, and Haiku's, of 11. */
    @Test
    void onOurOwnWebTheySpeakForEitherSide() {
        assertThat(small("8 6 4", "12 4 2", "14 5 1", "17 0 3").getFirst()).isEqualTo("Wrong without a word 0 times in 24, the best simple "
                + "version (one prompt with a row for each page) 4 times; false \"they disagree\": 3, against 2 (one prompt with a row for "
                + "each page), and more often right (17 against 14, 12, 8).");
        assertThat(claude("9 0 0", "8 1 0", "10 0 0", "10 0 0").getFirst()).startsWith("With a strong model, start with one prompt whose "
                + "rows code adds up");
    }
}
