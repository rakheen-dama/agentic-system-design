package com.agenticsystemdesign.promptchaining.check;

import static com.agenticsystemdesign.promptchaining.chain.Harness.facts;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.promptchaining.chain.ChainReport;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Status;
import com.agenticsystemdesign.promptchaining.chain.Harness;
import com.agenticsystemdesign.promptchaining.check.Outcome.NoAnswer;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.Outcome.Refused;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.Maker;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import com.agenticsystemdesign.promptchaining.gateway.ModelResponse;
import com.agenticsystemdesign.promptchaining.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.promptchaining.gateway.ModelResponse.Usage;
import java.util.List;
import org.junit.jupiter.api.Test;

class GateEdgesTest {

    private static final MakersFile MAKERS = new MakersFile(List.of(new Maker("Jabez Harker", 1880, 1910),
            new Maker("Una O'Dell", 1850, 1870), new Maker("Zoë Lund", 1850, 1870)));
    private static final String NOT_JSON = "the reply isn't the JSON that was asked for";

    @Test
    void aReplyThatCannotBeReadIsRefusedAndNeverThrows() {
        Exhibit clock = clock("HARKER on the back plate, 1893.");
        for (String reply : new String[] {"", "null", "[]", "42", "{\"maker\": \"Jabez Har", "Jabez Harker, 1893",
                "{\"made_year\": 1893}", "{\"maker\": \"Jabez Harker\"}", "{\"maker\": null, \"made_year\": 1893}",
                "{\"maker\": \"Jabez Harker\", \"made_year\": \"1893\"}",
                "{\"maker\": \"Jabez Harker\", \"made_year\": 1893.5}",
                "{\"maker\": \"Jabez Harker\", \"made_year\": 99999999999}"}) {
            assertThat(CheckedFacts.check(clock, MAKERS, reply)).as(reply)
                    .isEqualTo(new Refused<>(List.of(NOT_JSON)));
        }
        assertThat(CheckedFacts.check(clock, MAKERS, facts("Somebody Else", 1893)).reasons())
                .containsExactly("maker: Somebody Else isn't one of the file's makers whom the notes mention");
        assertThat(CheckedFacts.check(clock("Harker's, no date."), MAKERS, facts("Jabez Harker", 1893)).reasons())
                .containsExactly("made_year: there is no year in the notes");
    }

    /** "I don't know" stays that, whatever stands beside it: refused as broken JSON, it would be sent back. */
    @Test
    void nobodyIsAnAnswerWithoutAYearToo() {
        assertThat(CheckedFacts.check(clock("Harker, 1893."), MAKERS, "{\"maker\": \"NOT_LISTED\"}"))
                .isInstanceOf(NoAnswer.class);
    }

    @Test
    void aReplyCutOffAtItsLimitIsRefusedEvenIfItWouldPass() {
        Harness museum = new Harness();
        museum.model.enqueueReply(facts("Edith Varrick", 1866)).enqueue(GateEdgesTest::cutOff)
                .enqueue(GateEdgesTest::cutOff);

        ChainReport report = museum.pass(museum.record("compass"));

        assertThat(report.status()).isEqualTo(Status.STOPPED);
        assertThat(report.problems()).containsExactly("it stops in the middle");
        assertThat(museum.lastMessage(3))
                .isEqualTo("This text can't be used:\n- it stops in the middle\nWrite it again.");
    }

    private static ModelResponse cutOff(ModelRequest request) {
        return new ModelResponse("scripted", "Edith Varrick made this in 1866, and", "", List.of(), FinishReason.LENGTH,
                new Usage(0, 9, 0, 0), 0, -1, 0);
    }

    @Test
    void theNotesNameAMakerInAnyCaseButOnlyAsAWholeWord() {
        assertThat(MAKERS.mentionedIn(List.of("HARKER on the back plate"))).extracting(Maker::name)
                .containsExactly("Jabez Harker");
        assertThat(MAKERS.mentionedIn(List.of("O'Dell's, not Harker's."))).hasSize(2);
        MakersFile accents = new MakersFile(List.of(new Maker("Ida Müller", 1880, 1910)));
        for (String note : List.of("Müller's work.", "Mu\u0308ller's work.", "MÜLLER")) {
            assertThat(accents.mentionedIn(List.of(note))).as(note).hasSize(1);
        }
        assertThat(accents.mentionedIn(List.of("Muller's work."))).as("another name").isEmpty();
        assertThat(MAKERS.mentionedIn(List.of("_Harker_ on the back"))).hasSize(1);
        assertThat(MAKERS.mentionedIn(List.of("The Harkers came later.", "éHarker"))).isEmpty();
        assertThat(clock("Made 1893, no. 18934, c.1901, again 1893.").yearsInNotes()).containsExactly(1893, 1901);
    }

    @Test
    void aTextIsHeldToNameYearNumbersAndLength() {
        for (String good : List.of("Una O'Dell made it in 1866.", "UNA  O\u2019DELL, c.1866",
                "*Una O'Dell*, 1866: 97cm", "1866 " + "tall ".repeat(47) + "Una O'Dell")) {
            assertThat(text(good)).as(good).isInstanceOf(Passed.class);
        }
        assertThat(text("Jabez Harker made it in 1866.").reasons())
                .containsExactly("it doesn't name the maker, Una O'Dell");
        assertThat(text("Una O'Dell made it.").reasons()).containsExactly("it doesn't give the year, 1866");
        assertThat(text("Una O'Dell, 18661").reasons())
                .containsExactly("it doesn't give the year, 1866", "the facts don't have the number 18661");
        assertThat(text("Una O'Dell, 1,866").reasons())
                .containsExactly("it doesn't give the year, 1866", "the facts don't have the number 1,866");
        assertThat(text("Una O'Dell, 1866, 98 cm").reasons()).containsExactly("the facts don't have the number 98");
        assertThat(text("1866 " + "tall ".repeat(48) + "Una O'Dell").reasons())
                .containsExactly("it has 51 words, and the limit is 50");
    }

    /** Two ways to write the same name: an accent of its own, and a space that doesn't break. */
    @Test
    void aNameIsTheSameNameHoweverItsLettersAreStored() {
        var facts = (Passed<CheckedFacts>) CheckedFacts.check(clock("Lund, 1866."), MAKERS, facts("Zoë Lund", 1866));
        for (String zoe : List.of("Zoë Lund", "Zoe\u0308 Lund", "Zoë\u00a0Lund")) {
            assertThat(CheckedText.check(facts.value(), TextKind.LABEL, zoe + " made it in 1866.")).as(zoe)
                    .isInstanceOf(Passed.class);
        }
    }

    /** "Edith Varrickson" is somebody else. */
    @Test
    void aTextHasToNameTheMakerInWholeWords() {
        for (String good : List.of("Una O'Dell's clock, 1866", "Una O\u2019Dell\u2019s clock, 1866",
                "By Una O'Dell. 1866", "(Una O'Dell, 1866)", "_Una O'Dell_, 1866", "**Una** O'Dell, 1866")) {
            assertThat(text(good)).as(good).isInstanceOf(Passed.class);
        }
        for (String other : List.of("Una O'Dellson, 1866", "Luna O'Dell, 1866", "Una O'Dellé, 1866",
                "ÉUna O'Dell, 1866", "Una O'Dell2, 1866")) {
            assertThat(text(other).reasons()).as(other).contains("it doesn't name the maker, Una O'Dell");
        }
    }

    /** The notes are where other years come from: a text may only have the one that was checked. */
    @Test
    void aNumberFromTheNotesIsNoNumberFromTheFacts() {
        var facts = (Passed<CheckedFacts>) CheckedFacts.check(clock("O'Dell, 1866. Her shop from 1859."),
                MAKERS, facts("Una O'Dell", 1866));

        assertThat(CheckedText.check(facts.value(), TextKind.LABEL, "Una O'Dell, 1866, in her shop of 1859").reasons())
                .containsExactly("the facts don't have the number 1859");
    }

    @Test
    void theGateAndTheInstructionAgreeOnEveryLimit() {
        assertThat(TextKind.values()).allSatisfy(kind ->
                assertThat(kind.instruction()).contains("in at most " + kind.maxWords() + " words"));
    }

    private static Outcome<CheckedText> text(String label) {
        var facts = (Passed<CheckedFacts>) CheckedFacts.check(clock("O'Dell, 1866."), MAKERS,
                facts("Una O'Dell", 1866));
        return CheckedText.check(facts.value(), TextKind.LABEL, label);
    }

    private static Exhibit clock(String note) {
        return new Exhibit("clock", "Wall clock", "Oak, 97 cm tall.", List.of(note));
    }
}
