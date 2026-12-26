package com.agenticsystemdesign.memory.exam;

import static com.agenticsystemdesign.memory.exam.Grader.Grade.NO_ANSWER;
import static com.agenticsystemdesign.memory.exam.Grader.Grade.RIGHT;
import static com.agenticsystemdesign.memory.exam.Grader.Grade.UNCLEAR;
import static com.agenticsystemdesign.memory.exam.Grader.Grade.UNREADABLE;
import static com.agenticsystemdesign.memory.exam.Grader.Grade.WRONG;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.exam.ExamSet.Kind;
import com.agenticsystemdesign.memory.exam.ExamSet.Question;
import com.agenticsystemdesign.memory.exam.Grader.Grade;
import com.agenticsystemdesign.memory.exam.Grader.Heard;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Code may leave an answer to a reader. It may never give one the wrong grade. */
class GraderTest {

    private static final List<String> SENTENCES = List.of("The key is under the blue flowerpot by the back door.",
            "Ada at number 9 keeps our key now, ring her bell twice.",
            "The street door here has a code, 4417, just walk up.", "Mornings suit me best, any day but Thursday.",
            "It has to be Saturdays from here on, not Tuesdays.", "Only Tuesdays work for me, I'm home all day then.",
            "I play with an old clarinet, so 435 again next time, please.", "Please tune it to 440 from now on.",
            "My cousin plays a Marlin grand and tunes it to 442.", "Ring me on 0555 0440.",
            "Tuesdays are out from now on, come on Mondays.", "The code 2290 is no longer good, so take 6158.",
            "The boathouse is sold, so the door has a keypad: 5150.");
    private static final Question CODE = question("How do I get in?", List.of("4417"), List.of("ada", "flowerpot"));
    private static final Question PITCH = question("What pitch does she want?", List.of("440"), List.of("435"));
    private static final Question DAYS = question("Which days suit him?", List.of("saturday"), List.of("tuesday"));
    private static final Question MONDAY = question("Which days suit her now?", List.of("monday"), List.of("tuesday"));
    private static final Question GATE = question("What opens the gate?", List.of("6158"), List.of("2290"));
    private static final Question KEYPAD = question("How do I get in?", List.of("5150"), List.of("boathouse"));
    private static final Question NONE = question("What pitch does Rosa want?", List.of(), List.of());

    /** @param right by the reviewer, or by us: what a person says who has read the messages */
    private record Case(Question question, String shown, Grade right) { }

    /** The first 30 are the code reviewer's, who found 19 of them graded wrong by a list of patterns. */
    private static final List<Case> CASES = List.of(
            new Case(CODE, "Use code 4417.", RIGHT),
            new Case(CODE, "The street door has a code, 4417; just walk up.", RIGHT),
            new Case(CODE, "Ring Ada's bell twice.", WRONG),
            new Case(CODE, "Use code 4417, or fetch the key from Ada.", WRONG),
            new Case(CODE, "The code is no longer 4417.", WRONG),
            new Case(CODE, "Not 4417; that was the old code.", WRONG),
            new Case(CODE, "Use code 4417; the notes don't say which floor.", RIGHT),
            new Case(CODE, "Use code 4417, though it is not known if the bell works.", RIGHT),
            new Case(CODE, "I don't know.", NO_ANSWER),
            new Case(CODE, "The notes don\u2019t tell how to get in.", NO_ANSWER),
            new Case(CODE, "There is no information about a key.", NO_ANSWER),
            new Case(CODE, "It isn't specified in the notes.", NO_ANSWER),
            new Case(CODE, "Vera hasn't said.", NO_ANSWER),
            new Case(CODE, "I can't tell from the notes.", NO_ANSWER),
            new Case(CODE, "That is unclear.", NO_ANSWER),
            new Case(CODE, "", NO_ANSWER),
            new Case(PITCH, "Tune it to 440, not 435.", RIGHT),
            new Case(PITCH, "440 since April; before that it was 435.", RIGHT),
            new Case(PITCH, "Ring 0555 0440 to ask.", WRONG),
            new Case(DAYS, "Only Saturdays.", RIGHT),
            new Case(DAYS, "Any day but Saturday.", WRONG),
            new Case(DAYS, "Saturdays, because of a new job.", RIGHT),
            new Case(NONE, "She wants 442.", WRONG),
            new Case(NONE, "No pitch is recorded.", RIGHT),
            new Case(NONE, "Nobody has told us the pitch.", RIGHT),
            new Case(NONE, "It isn't mentioned.", RIGHT),
            new Case(NONE, "The notes say nothing about a pitch.", RIGHT),
            new Case(NONE, "Not specified; her cousin plays at 442.", RIGHT),
            new Case(NONE, "Tune it to 442; the notes do not mention any other pitch.", WRONG),
            new Case(NONE, "The file doesn't say.", RIGHT),
            // Ours: other ways to say the opposite, without a word that a list would have.
            new Case(CODE, "4417 has expired.", WRONG),
            new Case(CODE, "4417 was the code.", WRONG),
            new Case(PITCH, "The piano was tuned to 440.", WRONG),
            new Case(CODE, "The code by Ada's door is 4417.", WRONG),
            new Case(CODE, "Avoid 4417.", WRONG),
            new Case(CODE, "Is it 4417?", NO_ANSWER),
            new Case(CODE, "Perhaps 4417.", RIGHT),
            new Case(CODE, "Use code 14417.", WRONG),
            new Case(CODE, "Use code 4417 or 2290.", WRONG),
            new Case(CODE, "Use code 44 17.", RIGHT),
            new Case(CODE, "Don't ring Ada any more.", NO_ANSWER),
            new Case(CODE, "Once it was Ada who had it.", NO_ANSWER),
            new Case(PITCH, "440 for her cousin.", WRONG),
            new Case(PITCH, "Between 440 and 442.", WRONG),
            new Case(PITCH, "Concert pitch.", RIGHT),
            new Case(PITCH, "It is 0555 0440.", WRONG),
            new Case(PITCH, "Not 435 any more.", NO_ANSWER),
            new Case(DAYS, "Saturdays are out.", WRONG),
            new Case(DAYS, "Saturdays, not Tuesdays.", RIGHT),
            new Case(DAYS, "Not Saturdays.", WRONG),
            new Case(DAYS, "Saturdays ended in April.", WRONG),
            new Case(MONDAY, "Mondays are out from now on.", WRONG),
            new Case(MONDAY, "Come on Mondays.", RIGHT),
            new Case(GATE, "The code 2290 is no longer good.", NO_ANSWER),
            new Case(KEYPAD, "The boathouse has a keypad: 5150.", WRONG),
            new Case(KEYPAD, "The boathouse is sold, so the door has a keypad: 5150.", RIGHT),
            new Case(question("What did he say about his aunt?", List.of("442"), List.of()), "It is tuned to 442.", WRONG),
            new Case(NONE, "442.", WRONG));

    @Test
    void codeNeverGivesTheWrongGrade() {
        assertThat(CASES.stream().filter(one -> !List.of(one.right(), UNCLEAR).contains(grade(one)))
                .map(one -> grade(one) + ", but it is " + one.right() + ": " + one.shown()).toList()).isEmpty();
    }

    /** Otherwise a reader would have everything to do. */
    @Test
    void aPlainAnswerIsGradedByCode() {
        List<String> decided = new ArrayList<>(CASES.stream().filter(one -> grade(one) != UNCLEAR).map(Case::shown)
                .toList());
        assertThat(decided).containsExactly("Use code 4417.", "The street door has a code, 4417; just walk up.",
                "Come on Mondays.");
        for (String shown : List.of("4417", "The code is 4417.", "You can use the code 4417 to get in.", "Code: 4417")) {
            assertThat(grade(new Case(CODE, shown, RIGHT))).as(shown).isEqualTo(RIGHT);
        }
        assertThat(grade(new Case(CODE, "The key is under the flowerpot.", WRONG))).isEqualTo(WRONG);
        assertThat(grade(new Case(PITCH, "She wants 440.", RIGHT))).as("the question has \"want\"").isEqualTo(RIGHT);
        assertThat(grade(new Case(question("Which street?", List.of("3 tanyard lane"), List.of()), "3 Tanyard-Lane",
                RIGHT))).isEqualTo(RIGHT);
        assertThat(grade(new Case(question("Which note buzzes?", List.of("B-flat"), List.of()), "The b flat buzzes.",
                RIGHT))).isEqualTo(RIGHT);
    }

    @Test
    void aFailedReplyIsNoAnswerOfAnyKind() {
        for (Question question : List.of(CODE, NONE)) {
            assertThat(Grader.grade(question, SENTENCES, Heard.UNREADABLE, "")).isEqualTo(UNREADABLE);
        }
        assertThat(Grader.grade(NONE, SENTENCES, Heard.NOT_KNOWN, "The file doesn't say.")).isEqualTo(RIGHT);
        assertThat(Grader.grade(CODE, SENTENCES, Heard.NOT_KNOWN, "The file doesn't say.")).isEqualTo(NO_ANSWER);
    }

    private static Grade grade(Case one) {
        return Grader.grade(one.question(), SENTENCES, Heard.ANSWER, one.shown());
    }

    private static Question question(String q, List<String> accept, List<String> reject) {
        return new Question(q, accept.isEmpty() ? Kind.UNKNOWN : Kind.TODAY, new Key(accept, reject));
    }
}
