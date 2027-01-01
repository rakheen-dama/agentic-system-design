package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Added;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Graded;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * For Claude Sonnet 5.6 a verdict has to come out whichever way "not known" with a source is counted, where nobody knows. Twelve
 * questions, and nobody knows the answer to three of them: Q3, Q4 and Q11.
 */
class BothCountsTest {

    private static final AuthorsWeb WEB = AuthorsWeb.read("1", WebCheckTest.rightWeb().toString());
    private static final ExamSet SET = new ExamSet(ExamSet.EXAM, WEB.questions(), WEB.decisions(), List.of());

    @TempDir private Path folder;

    /** Everybody is right, but for "Q0 MODULE NOT_KNOWN 1". */
    private ResultsFile file(String model, String... but) throws IOException {
        Map<String, String[]> changed = Arrays.stream(but).map(line -> line.split(" ")).collect(Collectors.toMap(
                one -> "1/" + one[0] + " " + one[1], one -> one));
        ResultsFile file = ResultsFile.open(folder.resolve(Arrays.hashCode(but) + model + ".jsonl"), new Setup("exam", "s", "webs", model, "s",
                "abc", "d"));
        for (ExamQuestion question : SET.questions()) {
            for (Who who : Sitting.of("claude-sonnet-5-6").asked()) {
                String[] one = changed.getOrDefault(question.id() + " " + who, new String[] {"", "", question.key().answer().split("-")[0],
                        "" + question.key().found()});
                int sources = Integer.parseInt(one[3]);
                file.add(new Result(question.id(), who, null, one[2], sources, who == Who.ONE_PROMPT ? new Added(one[2], sources) : null,
                        List.of(), List.of(), List.of(), null, List.of(), List.of(), 1));
            }
        }
        return file;
    }

    private List<String> sentences(String... but) throws IOException {
        ResultsFile file = file("claude-sonnet-5-6", but);
        List<Graded> all = Score.grade(SET.questions(), file);
        return ExamTable.sentences(SET, all, Score.of(all), PartB.of(SET, file, Marks.NONE, Marks.NONE), true, true);
    }

    private static String[] of(Who who, String says, String... questions) {
        return Arrays.stream(questions).map(question -> question + " " + who + " " + says).toArray(String[]::new);
    }

    private static String[] all(String[]... some) {
        return Arrays.stream(some).flatMap(Arrays::stream).toArray(String[]::new);
    }

    /** As it was on Haiku: three more right by the one count, and none by the other. */
    @Test
    void aVerdictThatHangsOnThatGradeIsUndecidedWithBothNumbers() throws IOException {
        List<String> said = sentences(all(of(Who.ONE_PROMPT, "NOT_KNOWN 1", "Q3", "Q4", "Q11"),
                of(Who.CAREFUL_AGENT, "NOT_KNOWN 2", "Q3", "Q4", "Q11")));
        assertThat(said.getFirst()).startsWith("Undecided: the two ways of counting come to two verdicts; false \"they disagree\": 0, against 0")
                .endsWith(", and who is more often right is undecided.").doesNotContain("Worth", "start with");
        assertThat(said.get(1)).isEqualTo("Right, with \"not known\" beside a source counted as too careful where nobody knows, or as right: "
                + "one careful agent 9 or 12 (silently wrong 0), one prompt with a row for each page 9 or 12 (silently wrong 0), one prompt "
                + "whose rows code adds up 9 or 12 (silently wrong 0), this module 12 or 12 (silently wrong 0).");
        assertThat(said).contains("Undecided: whether one call, and the same rule in code, did as well.").noneMatch(one -> one.startsWith("One call"))
                .noneMatch(one -> one.startsWith("Episode") || one.startsWith("The proposer")).last().asString().startsWith("Misread");
    }

    @Test
    void aVerdictThatComesOutBothWaysIsSaidWithThePlansNumbers() throws IOException {
        String[] wrong = all(of(Who.ONE_PROMPT, "NOT_KNOWN 0", "Q0", "Q1"), of(Who.CAREFUL_AGENT, "NOT_KNOWN 0", "Q0", "Q1", "Q2"),
                of(Who.ONE_PROMPT, "70 3", "Q2"), of(Who.ONE_PROMPT, "NOT_KNOWN 1", "Q3"));
        List<String> said = sentences(wrong);
        assertThat(said.getFirst()).startsWith("Worth its 0 calls with a strong model, too: right 9 against this module's 12;")
                .endsWith(", and more often right (12 against 8, 8, 9).");
        assertThat(said.get(1)).contains("one prompt with a row for each page 8 or 9 (");
        assertThat(said).noneMatch(one -> one.contains("ndecided"));
    }

    /** The verdict is the same both ways, and the best simple version, against which "they disagree" is counted, isn't. */
    @Test
    void whoTheBestRivalIsHasToComeOutBothWaysToo() throws IOException {
        List<String> said = sentences(all(of(Who.ONE_PROMPT, "NOT_KNOWN 0", "Q0", "Q1", "Q2"), of(Who.ONE_PROMPT, "NOT_KNOWN 1", "Q3", "Q4"),
                of(Who.CAREFUL_AGENT, "NOT_KNOWN 0", "Q0", "Q1", "Q2", "Q5")));
        assertThat(said.getFirst()).startsWith("Worth its 0 calls with a strong model, too: right 8 against this module's 12; false "
                + "\"they disagree\", against the best simple version: undecided, and more often right");
    }

    /** "Not known" beside a source where somebody knows is too careful either way, and so is a sum of them. */
    @Test
    void onlyWhereNobodyKnowsIsTheGradeOpen() throws IOException {
        assertThat(sentences(of(Who.ONE_PROMPT, "NOT_KNOWN 1", "Q0", "Q5", "Q7")).get(1)).contains("one prompt with a row for each page 9 or 9 (");
        assertThat(sentences(of(Who.MODULE, "YES 1", "Q4")).get(1)).as("an answer is no \"not known\"").contains("this module 11 or 11 (silently wrong 1)");
    }

    @Test
    void whatIsSaidOfOneVersionOnlyHasToComeOutBothWaysToo() throws IOException {
        List<String> others = new ArrayList<>(List.of("Q0", "Q1", "Q2", "Q5", "Q6", "Q7", "Q8", "Q9", "Q10"));
        String[] noUse = of(Who.CAREFUL_AGENT, "NO_USABLE_REPLY 0", others.toArray(String[]::new));
        assertThat(sentences(noUse)).contains("one careful agent: of no use: 3 of 12 right, and \"not known\" to everything gets 3.");
        String[] almost = of(Who.CAREFUL_AGENT, "NO_USABLE_REPLY 0", others.subList(0, 8).toArray(String[]::new));
        assertThat(sentences(all(almost, of(Who.CAREFUL_AGENT, "NOT_KNOWN 1", "Q3")))).as("3 by the one count, and 4 by the other")
                .contains("Undecided: whether one careful agent is of any use.").noneMatch(one -> one.contains("of no use"));
    }

    /** The tables of the other two models were printed without this rule, and stay so. */
    @Test
    void theRuleIsForSonnetOnly() throws IOException {
        String[] open = all(of(Who.ONE_PROMPT, "NOT_KNOWN 1", "Q3", "Q4", "Q11"), of(Who.CAREFUL_AGENT, "NOT_KNOWN 2", "Q3", "Q4", "Q11"));
        ResultsFile sonnet = file("claude-sonnet-5-6", open);
        assertThat(ExamTable.print(SET, sonnet, folder.resolve("no readers"))).anyMatch(line -> line.startsWith("- Undecided"));
        List<Graded> all = Score.grade(SET.questions(), sonnet);
        assertThat(new Outcomes(Score.of(all), true).sentences().getFirst()).startsWith("Worth its");
        assertThat(all).extracting(Graded::line).doesNotContain(Line.PLAIN_AGENT);
    }
}
