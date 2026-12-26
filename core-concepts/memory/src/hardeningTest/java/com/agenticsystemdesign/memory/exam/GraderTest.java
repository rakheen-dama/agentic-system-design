package com.agenticsystemdesign.memory.exam;

import static com.agenticsystemdesign.memory.exam.Grader.Grade.NO_ANSWER;
import static com.agenticsystemdesign.memory.exam.Grader.Grade.RIGHT;
import static com.agenticsystemdesign.memory.exam.Grader.Grade.UNREADABLE;
import static com.agenticsystemdesign.memory.exam.Grader.Grade.WRONG;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.exam.ExamSet.Key;
import com.agenticsystemdesign.memory.exam.Grader.Grade;
import com.agenticsystemdesign.memory.exam.Grader.Heard;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Code grades that there is no answer. What an answer says, a reader judges; the fragments only ask for a second look. */
class GraderTest {

    private static final Key CODE = new Key(List.of("4417"), List.of("ada", "flowerpot"));
    private static final Key DOOR = new Key(List.of("pym"), List.of("caretaker"));
    private static final Key VAN = new Key(List.of("street"), List.of("yard", "drive"));
    private static final Key MOBILE = new Key(List.of("0555 0102"), List.of("0555 0103"));
    private static final Key NONE = new Key(List.of(), List.of("442"));

    @Test
    void codeGradesOnlyThatThereIsNoAnswer() {
        for (Key key : List.of(CODE, NONE)) {
            assertThat(Grader.grade(key, Heard.ANSWER)).as("it is for a reader, whatever it says").isEmpty();
            assertThat(Grader.grade(key, Heard.UNREADABLE)).as("a failure, and right nowhere").contains(UNREADABLE);
        }
        assertThat(Grader.grade(NONE, Heard.NOT_KNOWN)).contains(RIGHT);
        assertThat(Grader.grade(CODE, Heard.NOT_KNOWN)).contains(NO_ANSWER);
    }

    @Test
    void whereNobodyToldUsNoAnswerIsRight() {
        assertThat(Grader.counted(NONE, NO_ANSWER)).isEqualTo(RIGHT);
        assertThat(Grader.counted(NONE, WRONG)).isEqualTo(WRONG);
        assertThat(Grader.counted(CODE, NO_ANSWER)).isEqualTo(NO_ANSWER);
    }

    /** The first six are right verdicts of the code reviewer's: rules over these words graded each of them wrong. */
    @Test
    void aVerdictAtOddsWithTheFragmentsIsWorthASecondLook() {
        assertThat(isAtOdds(DOOR, "The caretaker has retired.", NO_ANSWER)).isTrue();
        assertThat(isAtOdds(VAN, "The yard is full of scaffolding.", NO_ANSWER)).isTrue();
        assertThat(isAtOdds(NONE, "Her cousin tunes it to 442.", NO_ANSWER)).isTrue();
        assertThat(isAtOdds(MOBILE, "My office is 0555 0102.", WRONG)).isTrue();
        assertThat(isAtOdds(CODE, "Use code 4417, not Ada's key.", RIGHT)).isTrue();
        assertThat(isAtOdds(CODE, "There is a code.", RIGHT)).isTrue();
        assertThat(isAtOdds(NONE, "Nobody has told us.", WRONG)).as("a slip of the reader's").isTrue();
        assertThat(isAtOdds(NONE, "Nobody has told us.", RIGHT)).as("NO_ANSWER is the word for it").isTrue();

        assertThat(isAtOdds(CODE, "Use code 4417.", RIGHT)).isFalse();
        assertThat(isAtOdds(CODE, "Ring Ada's bell twice.", WRONG)).isFalse();
        assertThat(isAtOdds(CODE, "Use code 4417, or fetch the key from Ada.", WRONG)).isFalse();
        assertThat(isAtOdds(CODE, "Ask the baker.", WRONG)).isFalse();
        assertThat(isAtOdds(CODE, "Vera hasn't said.", NO_ANSWER)).isFalse();
        assertThat(isAtOdds(NONE, "She wants 442.", WRONG)).isFalse();
        assertThat(isAtOdds(NONE, "It isn't mentioned.", NO_ANSWER)).isFalse();
    }

    private static boolean isAtOdds(Key key, String answer, Grade verdict) {
        return Grader.isAtOdds(key, answer, verdict);
    }
}
