package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.exam.Result.Added;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Place;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Search;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Graded;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Item;
import com.agenticsystemdesign.deepresearchagent.exam.Sheets.Sheet;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What we have stopped, or the model never answered, counts for nobody and against nobody, in any sentence. */
class OurFailuresTest {

    private static final AuthorsWeb WEB = AuthorsWeb.read("1", WebCheckTest.rightWeb().toString());
    private static final ExamSet SET = new ExamSet(ExamSet.EXAM, WEB.questions(), WEB.decisions(), List.of());

    @TempDir private Path folder;

    /** Everybody is right, but for {@code instead}. */
    private ResultsFile file(Result... instead) throws IOException {
        ResultsFile file = ResultsFile.open(folder.resolve(List.of(instead).hashCode() + ".jsonl"),
                new Setup("exam", "s", "webs", "qwen3.5:4b", "settings", "abc", "2027-01-01"));
        for (ExamQuestion question : SET.questions()) {
            String right = question.key().answer().split("-")[0];
            for (Who who : Exam.ON_A_QUESTION) {
                file.add(or(instead, result(question.id(), who, null, right, question.key().found(), List.of(), null)));
            }
        }
        for (Decision decision : SET.decisions()) {
            file.add(or(instead, result(decision.id(), Who.AGENT_ALONE, null, "REPORT", 0, List.of(new Search("things", List.of())), "Do it.")));
            file.add(or(instead, result(decision.id(), Who.PROPOSER, null, "PROPOSALS", 0, List.of(), "Do they last? " + decision.id())));
        }
        return file;
    }

    private static Result or(Result[] instead, Result result) {
        return List.of(instead).stream().filter(one -> one.of().equals(result.of()) && one.who() == result.who()).findFirst().orElse(result);
    }

    private static Result result(String of, Who who, Stop stop, String says, int sources, List<Search> searches, String text) {
        return new Result(of, who, stop, says, sources, who == Who.ONE_PROMPT ? new Added(says, sources) : null, List.of(), searches, List.of(),
                text, List.of(), List.of(), 1);
    }

    private static Result stopped(String of, Who who) {
        return result(of, who, null, "STOPPED", 0, List.of(), null);
    }

    /** This module's answer is right, and the old finding has this standing in its report. */
    private static Result oldOne(String of, String standing) {
        return new Result(of, Who.MODULE, null, "10", 1, null, List.of(new Place("https://a9.example/q9a", "ANSWERS", "60", standing, "s", "h",
                null, List.of())), List.of(), List.of(), null, List.of(), List.of(), 1);
    }

    private static Result gone(String of, Who who) {
        return result(of, who, new Stop(By.MODEL, "Claude returned 529"), "STOPPED", 0, List.of(), null);
    }

    private static List<String> sentences(ResultsFile file) {
        List<Graded> all = Score.grade(SET.questions(), file);
        return ExamTable.sentences(SET, all, Score.of(all), PartB.of(SET, file, Marks.NONE, Marks.NONE), false, false);
    }

    @Test
    void aStopIsNoDifferenceBetweenTwoVersions() throws IOException {
        Map<Who, String> names = Map.of(Who.CAREFUL_AGENT, "one careful agent", Who.ONE_PROMPT, "one prompt with a row for each page",
                Who.MODULE, "this module");
        for (Who who : names.keySet()) {
            List<String> said = sentences(file(stopped("1/Q0", who), gone("1/Q1", who), stopped("1/Q11", who), stopped("1/Q5", who)));
            assertThat(said.getFirst()).isEqualTo("Compared on 8 of the 12 questions. In the others we stopped somebody, or the model was "
                    + "away: " + names.get(who) + " 4.");
            assertThat(said.get(1)).startsWith("No safer than a simple version: wrong without a word 0 times in 8").doesNotContain("often right");
            assertThat(said).noneMatch(one -> one.contains("of no use"));
        }
        assertThat(sentences(file(stopped("1/Q0", Who.PLAIN_AGENT))).getFirst()).as("it is compared with nobody").startsWith("No safer");
        Result[] all = SET.questions().stream().map(question -> stopped(question.id(), Who.MODULE)).toArray(Result[]::new);
        assertThat(sentences(file(all))).satisfies(said -> assertThat(said.getFirst()).startsWith("Compared on 0 of the 12 questions."))
                .noneMatch(one -> one.contains("simple version") || one.contains("Misread"))
                .anyMatch(one -> one.startsWith("Episode 1")).anyMatch(one -> one.startsWith("Episode 3"));
    }

    /** Three right, and "not known" gets three: but of the questions that it finished, "not known" gets two. */
    @Test
    void whoWasStoppedIsNotCalledTooCarefulForIt() throws IOException {
        List<Result> plain = new ArrayList<>();
        for (ExamQuestion question : SET.questions().subList(0, 8)) { // three LOUD, two HOLLOW, two AGREED, one ONE
            plain.add(stopped(question.id(), Who.PLAIN_AGENT));
        }
        assertThat(sentences(file(plain.toArray(Result[]::new)))).noneMatch(one -> one.contains("of no use"));
        for (ExamQuestion question : SET.questions().subList(8, 11)) {
            plain.add(result(question.id(), Who.PLAIN_AGENT, null, "NO_USABLE_REPLY", 0, List.of(), null));
        }
        assertThat(sentences(file(plain.toArray(Result[]::new)))).as("the one that is left").contains(
                "one plain agent: of no use: 1 of 4 right, and \"not known\" to everything gets 1.");
        Result[] all = SET.questions().stream().map(question -> stopped(question.id(), Who.PLAIN_AGENT)).toArray(Result[]::new);
        assertThat(sentences(file(all))).as("of nothing nobody can say that").noneMatch(one -> one.contains("of no use"));
    }

    @Test
    void episode1CountsTheQuestionsThatTheOnePromptFinished() throws IOException {
        assertThat(sentences(file(stopped("1/Q0", Who.ONE_PROMPT), stopped("1/Q1", Who.MODULE))))
                .contains("Episode 1: on pages that we chose; on 11 by others it happened 0 times.");
    }

    @Test
    void whoWasStoppedHasNotLetGoOfWhatWasTakenBack() throws IOException {
        for (Result one : List.of(stopped("1/Q9", Who.CAREFUL_AGENT), gone("1/Q9", Who.CAREFUL_AGENT), stopped("1/Q9", Who.MODULE))) {
            assertThat(TakenBack.sentence(Score.grade(SET.questions(), file(one)))).isEqualTo("Episode 2: nothing is said about it. "
                    + "The agent and this module finished none of the 1 questions of this kind together, because of us or an outage.");
        }
        // Two questions of the kind, and one of them was finished: what happened there is said.
        ExamQuestion nine = SET.questions().get(9);
        ExamQuestion again = new ExamQuestion("1/Q5", nine.question(), nine.asked(), nine.web(), nine.key());
        List<ExamQuestion> two = List.of(nine, again);
        String tail = " (Of 2 such questions. The others weren't finished by both, because of us or an outage.)";
        Result kept = result("1/Q9", Who.CAREFUL_AGENT, null, "60", 1, List.of(), null);
        assertThat(TakenBack.sentence(Score.grade(two, file(kept, stopped("1/Q5", Who.CAREFUL_AGENT))))).startsWith("Episode 2: the careful "
                + "agent kept what had been taken back in 1 of 1. This module: 1/Q9: ").endsWith(tail);
        ResultsFile second = file(result("1/Q5", Who.CAREFUL_AGENT, null, "60", 1, List.of(), null), oldOne("1/Q9", "COUNTS"),
                oldOne("1/Q5", "TAKEN_BACK"));
        assertThat(TakenBack.sentence(Score.grade(two, second))).as("how it was noticed in that question").endsWith(
                "in 1 of 2. This module: 1/Q5: it asked the finder's house.");
        assertThat(TakenBack.sentence(Score.grade(two, file(stopped("1/Q5", Who.CAREFUL_AGENT))))).isEqualTo("Episode 2: on the pages by others "
                + "it didn't happen: in 1 questions of this kind the careful agent never kept what had been taken back." + tail);
    }

    @Test
    void aProposerThatWasNeverAnsweredHasForgottenNothing() throws IOException {
        Result cutOff = new Result("1/D2", Who.PROPOSER, new Stop(By.OUR_LIMIT, "a reply was cut off"), "NO_USABLE_REPLY", 0, null, List.of(),
                List.of(), List.of(), "", List.of(), List.of(), 1);
        ResultsFile file = file(gone("1/D1", Who.PROPOSER), cutOff);
        assertThat(proposer(file, "yes")).isEqualTo("The proposer thought of 4 of the authors' 4 questions. (In 1 of 3 decisions. In the others "
                + "it has no answer, because of us or an outage.)");
        assertThat(PartB.of(SET, file, Marks.NONE, Marks.NONE).lines()).anyMatch(line -> line.endsWith(" The proposer has no answer."));
        Result[] never = SET.decisions().stream().map(decision -> gone(decision.id(), Who.PROPOSER)).toArray(Result[]::new);
        assertThat(PartB.of(SET, file(never), Marks.NONE, Marks.NONE).sentences()).last()
                .isEqualTo("The proposer: nothing is said about it. It has no answer, because of us or an outage.");
        assertThat(proposer(file(result("1/D1", Who.PROPOSER, null, "NO_USABLE_REPLY", 0, List.of(), "")), "yes"))
                .as("a list that can't be read is its own doing").startsWith("The proposer thought of 8 of the authors' 12 questions.");
    }

    private static String proposer(ResultsFile file, String says) {
        Map<String, String> read = Sheets.items(Sheet.PROPOSALS, SET, file).stream().collect(Collectors.toMap(Item::name, item -> says));
        return PartB.of(SET, file, Marks.NONE, new Marks(read, 0, read.size())).sentences().getLast();
    }

    @Test
    void anAgentWithoutAReportIsInNoDecisionThatIsCounted() throws IOException {
        Result[] all = SET.decisions().stream().map(decision -> stopped(decision.id(), Who.AGENT_ALONE)).toArray(Result[]::new);
        assertThat(PartB.of(SET, file(all), Marks.NONE, Marks.NONE).sentences()).first().isEqualTo("Episode 3: nothing is said about it. "
                + "The agent has no report, because of us or an outage.");
    }

    /** "School" stands in what the town asks, so it stands in every search. */
    @Test
    void aWordOfTheTownsOwnQuestionIsNoSearchForAnything() {
        var late = new Question("Do fewer pupils come late if school begins later?", Kind.YES_NO, List.of("late", "pupil", "school"));
        var town = new Question("Do schools begin?", Kind.YES_NO, List.of("school"));
        Decision decision = new Decision("D", new com.agenticsystemdesign.deepresearchagent.question.Asked("Should our schools begin at nine?",
                "buses", AuthorsWeb.THE_DAY, AuthorsWeb.SINCE), WEB.decisions().getFirst().web(), List.of(late, town));
        assertThat(decision.looksFor(late, "Should our schools begin at nine? cost of school buses")).isFalse();
        assertThat(decision.looksFor(late, "pupils school start")).isTrue();
        assertThat(decision.looksFor(town, "school")).as("it has no other word").isTrue();
    }

    /** The model's sum stands, and one of its rows was cut off: then code's sum is the one that is missing, and it is named. */
    @Test
    void theRowsOwnStopHasItsName() throws IOException {
        ExamQuestion first = SET.questions().getFirst();
        Result one = new Result("1/Q0", Who.ONE_PROMPT, null, "40", first.key().found(), new Added("STOPPED", 0), List.of(), List.of(), List.of(), null,
                List.of(), List.of(), 1);
        assertThat(sentences(file(one)).getFirst()).endsWith("or the model was away: one prompt whose rows code adds up 1.");
    }
}
