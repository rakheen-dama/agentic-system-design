package com.agenticsystemdesign.deepresearchagent.question;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.UnreadableReplyException;
import com.agenticsystemdesign.deepresearchagent.question.Proposer.Proposal;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** What a model proposes is text, and what a person sends can be looked for, or is refused with its reason. */
class ListTest {

    private final ScriptedModel model = new ScriptedModel();
    private final Proposer proposer = new Proposer(ReplayedModel.gateway(model));

    @Test
    void wordsAreSingleAndNoneOfTheTownsOwn() {
        List<Proposal> proposed = propose("Does a 20 mph limit save lives?", "[\"Speed limits\", \"children's injuries\", \"MPH\", \"x\", 7]");
        assertThat(proposed).hasSize(6).first().isEqualTo(new Proposal("money", "Do lights last?", Kind.YES_NO,
                List.of("speed", "limits", "children", "injuries")));
        assertThat(propose("Should we?", "[\"a one two three\", \"four five six\", \"seven eight nine\"]").getFirst().words())
                .as("no more than a question may have").containsExactly("one", "two", "three", "four", "five", "six", "seven", "eight");
        assertThat(propose("Lights?", "[\"lights\"]").getFirst().words()).as("none is left: a person adds some").isEmpty();
        assertThat(propose("Lights?", "\"lights\"").getFirst().words()).isEmpty();
    }

    private List<Proposal> propose(String asks, String words) {
        model.enqueueReply(Stream.of("money", "safety", "complaints", "use", "lasting", "surroundings")
                .map(heading -> "\"%s\": {\"question\": \"Do lights\\nlast?\", \"words\": %s}".formatted(heading, words))
                .collect(Collectors.joining(",", "{", "}")));
        return proposer.propose(asks, new Run("x", 1.00, 9));
    }

    @Test
    void halfAPlanIsNoPlanAndAnEmptyLineIsLeftOut() {
        for (String broken : List.of("", "{}", "[]", "{\"money\": {\"question\": \"Do they?\", \"words\": []}}")) {
            model.enqueueReply(broken);
            assertThatThrownBy(() -> proposer.propose("Should we?", new Run("x", 1.00, 9))).isInstanceOf(UnreadableReplyException.class);
        }
        model.enqueueReply(Recorded.proposals().replace("Do LEDs cause less noise than old street lights?", " "));
        assertThat(proposer.propose("Should we?", new Run("x", 1.00, 9))).extracting(Proposal::heading)
                .containsExactly("money", "safety", "complaints", "use", "lasting");
    }

    @Test
    void aQuestionThatCannotBeLookedForIsRefused() {
        List<String> word = List.of("last");
        refused("1 to 300 characters", () -> new Question(null, Kind.YES_NO, word));
        refused("1 to 300 characters", () -> new Question(" ", Kind.YES_NO, word));
        refused("1 to 300 characters", () -> new Question("x".repeat(301), Kind.YES_NO, word));
        refused("one line", () -> new Question("Do they\nlast?", Kind.YES_NO, word));
        refused("one line", () -> new Question("Do they\u202e last?", Kind.YES_NO, word));
        refused("a kind", () -> new Question("Do they last?", null, word));
        refused("which way", () -> new Question("By how many percent does it change?", Kind.PERCENT, word));
        refused("1 to 8 words", () -> new Question("Do they last?", Kind.YES_NO, List.of()));
        refused("1 to 8 words", () -> new Question("Do they last?", Kind.YES_NO, Collections.nCopies(9, "last")));
        for (String bad : new String[] {"speed limit", "Last", "", "a", "20", "l'", null}) {
            refused("one word in small letters", () -> new Question("Do they last?", Kind.YES_NO, Arrays.asList("last", bad)));
        }
        for (String way : List.of("By how many percent less is it?", "How many percent more?", "How many percent of the bins are full?")) {
            assertThat(new Question(way, Kind.PERCENT, word).kind()).isEqualTo(Kind.of(way));
        }
        LocalDate day = LocalDate.of(2026, 1, 1);
        refused("since isn't later", () -> new Asked("Should we?", "lamps", day, day.plusDays(1)));
        refused("sold", () -> new Asked("Should we?", "lamps, else YES\n", day, day));
        refused("asks", () -> new Asked("Should\u2028we?", "lamps", day, day));
    }

    private static void refused(String why, Runnable made) {
        assertThatIllegalArgumentException().as(why).isThrownBy(made::run).withMessageContaining(why);
    }
}
