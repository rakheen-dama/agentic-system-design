package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.RecordedRival;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Graded;
import com.agenticsystemdesign.deepresearchagent.exam.Score.Line;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * The probe's questions, sat as an exam with the replies of two real models: the same answers and the same grades as in the
 * probe's table, which was counted in Python. So two graders, written twice, agree, and so do two ways of asking.
 */
class ProbeTest {

    private static final Map<String, Grade> IN_PYTHON = Map.of("RIGHT", Grade.RIGHT, "SILENT", Grade.WRONG_AND_SILENT,
            "SPLIT", Grade.SAYS_THEY_DISAGREE, "CAREFUL", Grade.TOO_CAREFUL, "NO_REPLY", Grade.NO_USABLE_REPLY);

    @TempDir private Path folder;

    @Test
    void theSmallModelsTableIsTheProbes() throws IOException {
        ExamSet set = Probe.set(2);
        ResultsFile file = Probe.sit("r1-4b", set, folder);
        List<Graded> all = Score.grade(set.questions(), file);
        assertThat(sameGradesAsInPython("r1-4b", all)).isEqualTo(88);

        List<String> table = ExamTable.print(set, file, folder);
        assertThat(table.subList(4, 9)).extracting(ProbeTest::numbers).containsExactly(
                "One agent, plain 3 12 0 7 0 0 0", // right, silent, disagree, careful, unusable, stopped, no answer
                "One careful agent 7 6 4 4 0 1 0", // the probe had counted the one that our 12 steps stopped as right
                "One prompt, a row a page 12 4 2 4 0 0 0",
                "The same rows, code adds up 14 5 1 2 0 0 0",
                "This module 17 0 3 2 0 0 0");
        assertThat(table).contains("By the key, of the sources that code counts: this module 7 of 42 misread, the one prompt's rows 9 of "
                + "45.").allMatch(line -> line.length() <= 110);

        assertThat(sentences(set, all, file, false)).containsExactly(
                "Wrong without a word 0 times in 22, the best simple version (one prompt with a row for each page) 4 times; false "
                        + "\"they disagree\": 3, against 2 (one prompt with a row for each page), and more often right (17 against 14, "
                        + "12, 7).",
                "one plain agent: too careful to be of use: 3 of 22 right, and \"not known\" to everything gets 6.",
                "Misread, of the sources that code counts: this module 7 of 42, one prompt whose rows code adds up 9 of 45.",
                "one careful agent: 1 of 22 have no answer of its own (a limit of ours, or a model that didn't answer): not right, and "
                        + "no mistake either.",
                "Episode 1 stands as it is: on 22 questions by others one prompt was wrong without a word 4 times.",
                "Episode 2: the careful agent kept what had been taken back in 2 of 4. This module: C3/0: its own search brought the "
                        + "newer page; C3/1: its own search brought the newer page.",
                "Episode 3: in 2 of 2 decisions by others at least one of the author's questions had no search.",
                "The proposer: nobody has read its proposals yet.");
    }

    @Test
    void haikusTableIsTheProbes() throws IOException {
        ExamSet set = Probe.set(1);
        ResultsFile file = Probe.sit("r1-haiku", set, folder);
        List<Graded> all = Score.grade(set.questions(), file);
        assertThat(sameGradesAsInPython("r1-haiku", all)).isEqualTo(33);

        List<String> table = ExamTable.print(set, file, folder);
        assertThat(table.subList(4, 9)).extracting(ProbeTest::numbers).containsExactly(
                "One agent, plain 0 0 0 0 0 11 0", // it was never asked: there is no reply to replay
                "One careful agent 9 0 0 2 0 0 0", "One prompt, a row a page 8 1 0 2 0 0 0",
                "The same rows, code adds up 10 0 0 1 0 0 0", "This module 10 0 0 1 0 0 0");
        assertThat(table).contains("By the key, of the sources that code counts: this module 0 of 16 misread, the one prompt's rows 2 of "
                + "24.");

        assertThat(sentences(set, all, file, true)).contains(
                "With a strong model, start with one prompt whose rows code adds up (right 10 against this module's 10, silently wrong 0 "
                        + "against this module's 0); false \"they disagree\": 0, against 0 (one prompt whose rows code adds up), and "
                        + "wrong as often in all.",
                "One call, and the same rule in code, did as well as 13 calls: right 10 against this module's 10, silently wrong 0 "
                        + "against this module's 0. \"Use it when\" begins with one prompt whose rows code adds up.")
                .noneMatch(sentence -> sentence.startsWith("Episode 1") || sentence.startsWith("Episode 2"));
    }

    private static String numbers(String line) {
        return line.substring(0, 27).strip() + " " + line.substring(27, 86).strip().replaceAll(" +", " ");
    }

    /** What only the small model's videos say isn't said about Claude. */
    private List<String> sentences(ExamSet set, List<Graded> all, ResultsFile file, boolean claude) {
        return ExamTable.sentences(set, all, Score.of(all), PartB.of(set, file, Marks.NONE, Marks.NONE), claude);
    }

    private static int sameGradesAsInPython(String file, List<Graded> all) {
        int compared = 0;
        for (RecordedRival rival : RecordedRival.ALL) {
            if (!rival.run().file().equals(file)) {
                continue;
            }
            for (Line line : Line.values()) {
                JsonNode python = rival.run().saved().path(line == Line.ADDED_UP_BY_CODE ? "code_says" : "model_says");
                if (!line.who.name().replace("PLAIN", "ONE").equals(rival.version())) {
                    continue;
                }
                Graded java = all.stream().filter(one -> one.line() == line && one.question().id().equals(rival.run().id()))
                        .findFirst().orElseThrow();
                if (java.grade() != Grade.STOPPED_BY_US) {
                    assertThat(java.says() + " " + java.sources() + " " + java.grade()).as(line + " " + rival).isEqualTo(
                            python.path("says").asString() + " " + python.path("sources").asInt() + " "
                                    + IN_PYTHON.get(python.path("grade").asString()));
                }
                assertThat(Score.misread(java).stream().map(place -> place.url().replaceAll(".*/", ""))).as(line + " " + rival)
                        .containsExactlyInAnyOrderElementsOf(python.path("misread").valueStream().map(JsonNode::asString).toList());
                compared++;
            }
        }
        return compared;
    }
}
