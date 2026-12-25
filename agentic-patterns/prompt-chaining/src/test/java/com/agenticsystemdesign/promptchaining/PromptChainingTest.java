package com.agenticsystemdesign.promptchaining;

import static com.agenticsystemdesign.promptchaining.chain.Harness.facts;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.promptchaining.chain.ChainRecord;
import com.agenticsystemdesign.promptchaining.chain.ChainReport;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Status;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Step;
import com.agenticsystemdesign.promptchaining.chain.Harness;
import com.agenticsystemdesign.promptchaining.check.CheckedFacts;
import com.agenticsystemdesign.promptchaining.check.Outcome;
import com.agenticsystemdesign.promptchaining.check.Outcome.NoAnswer;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.Outcome.Refused;
import com.agenticsystemdesign.promptchaining.check.TextKind;
import com.agenticsystemdesign.promptchaining.check.UncheckedAnswer;
import com.agenticsystemdesign.promptchaining.gateway.Message;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The lesson, step by step. The compass is signed "Thomas Varrick", but it was new in 1866, and by then the shop was
 * his daughter Edith's: he stopped working in 1859. The scripted model misreads it the way qwen3.5:4b does.
 */
class PromptChainingTest {

    private static final String THOMAS = facts("Thomas Varrick", 1866);
    private static final String EDITH = facts("Edith Varrick", 1866);
    private static final String NOT_LISTED = facts("NOT_LISTED", 1866);

    private final Harness museum = new Harness();

    @Test
    void withoutAGateOneMisreadFactReachesEveryText() {
        museum.model.enqueueReply(THOMAS);

        UncheckedAnswer answer = museum.ungated.run(museum.run(8), museum.exhibit("compass"));

        assertThat(answer.texts()).containsOnlyKeys(TextKind.values());
        assertThat(answer.texts().values()).allMatch(text -> text.contains("Thomas Varrick in 1866"));
        assertThat(museum.calls()).isEqualTo(4);
    }

    @Test
    void theSameMisreadStopsTheChainBeforeAnyTextIsWritten() {
        museum.model.enqueueReply(THOMAS).enqueueReply(THOMAS).enqueueReply(EDITH);

        ChainReport report = museum.pass(museum.record("compass"));

        assertThat(report.status()).isEqualTo(Status.STOPPED);
        assertThat(report.stoppedAt()).isEqualTo("FACTS");
        assertThat(report.problems()).containsExactly(
                "maker: Thomas Varrick worked from 1815 to 1859, so Thomas Varrick can't have made anything in 1866");
        assertThat(report.steps()).singleElement().matches(facts -> !facts.repaired(), "a refused repair is no repair");
        assertThat(report.texts()).isEmpty();
        assertThat(museum.calls()).as("one try and one repair").isEqualTo(2);

        // "I don't know" is an answer. Sent back as a mistake, the model would name somebody.
        Harness unsure = new Harness();
        unsure.model.enqueueReply(NOT_LISTED).enqueueReply(EDITH);
        assertStoppedForAPerson(unsure.pass(unsure.record("compass")));
        assertThat(unsure.calls()).as("nothing is sent back").isEqualTo(1);

        Harness unsureInTheRepair = new Harness();
        unsureInTheRepair.model.enqueueReply(THOMAS).enqueueReply(NOT_LISTED).enqueueReply(EDITH);
        assertStoppedForAPerson(unsureInTheRepair.pass(unsureInTheRepair.record("compass")));
        assertThat(unsureInTheRepair.calls()).isEqualTo(2);
    }

    private static void assertStoppedForAPerson(ChainReport report) {
        assertThat(report.status()).isEqualTo(Status.STOPPED);
        assertThat(report.stoppedAt()).isEqualTo("FACTS");
        assertThat(report.problems()).singleElement().asString().contains("a person has to look");
        assertThat(report.texts()).isEmpty();
    }

    @Test
    void oneRepairWithTheGatesReasonIsEnough() {
        museum.model.enqueueReply(THOMAS).enqueueReply(EDITH)
                .enqueueReply("A compass by Edith Varrick, 1866.")
                .enqueueReply("Look at this compass. Edith Varrick made it in 1866.")
                .enqueueReply("Edith Varrick made this compass in 1866!");

        ChainReport report = museum.pass(museum.record("compass"));

        assertThat(report.status()).isEqualTo(Status.DONE);
        assertThat(report.stoppedAt()).isNull();
        assertThat(museum.calls()).isEqualTo(5);
        assertThat(museum.lastMessage(2)).as("the repair says what is wrong").contains(
                "Thomas Varrick worked from 1815 to 1859, so Thomas Varrick can't have made anything in 1866");
        assertThat(museum.model.received().get(1).messages()).as("the notes and the refused reply are still there")
                .hasSize(4).startsWith(museum.model.received().get(0).messages().toArray(Message[]::new))
                .contains(Message.assistant(THOMAS));
        assertThat(report.steps().getFirst().repaired()).as("a person reads repaired facts first").isTrue();
        assertThat(report.steps()).filteredOn(Step::repaired).hasSize(1);

        ModelRequest label = museum.model.received().get(2);
        assertThat(label.messages().toString()).as("the label is written from the checked facts, not from the notes")
                .contains("Made by: Edith Varrick\nMade in: 1866").doesNotContain("Thomas", "receipt");
        assertThat(museum.lastMessage(4)).contains("Wall label:\nA compass by Edith Varrick, 1866.\n");
        assertThat(museum.lastMessage(5)).contains("Audio guide text:\nLook at this compass.");
        assertThat(report.texts()).containsEntry(TextKind.LABEL, "A compass by Edith Varrick, 1866.")
                .containsEntry(TextKind.AUDIO, "Look at this compass. Edith Varrick made it in 1866.")
                .containsEntry(TextKind.CHILDREN, "Edith Varrick made this compass in 1866!");
    }

    /** What the gate can tell, and what it can't. It knows who worked when; it doesn't know who made what. */
    @Test
    void aMisreadThatFitsTheMakersFilePassesTheGate() {
        assertThat(gate("compass", "Edith Varrick", 1866)).isInstanceOf(Passed.class);
        assertThat(gate("figurehead", "Rufus Tean", 1847)).isInstanceOf(Passed.class);
        assertThat(gate("quilt", "Martha Orme", 1872)).isInstanceOf(Passed.class);
        assertThat(correctedTelescope("Phoebe Rusk", 1802)).isInstanceOf(Passed.class);
        assertThat(gate("compass", "Edith Varrick", 1859)).as("her first year").isInstanceOf(Passed.class);
        assertThat(gate("compass", "Thomas Varrick", 1859)).as("his last year").isInstanceOf(Passed.class);

        assertThat(gate("compass", "Thomas Varrick", 1866)).isInstanceOf(Refused.class);
        assertThat(gate("telescope", "Phoebe Rusk", 1812)).isInstanceOf(Refused.class);
        assertThat(gate("compass", "Edith Varrick", 1852)).as("an invented year; hers is in the notes")
                .isEqualTo(new Refused<>(
                        List.of("made_year: 1852 isn't in the notes; the years there are 1859, 1866")));
        assertThat(gate("telescope", "Phoebe Rusk", 1799).reasons()).as("no year in the notes is one of hers")
                .hasSize(2).last().asString().endsWith("can't have made anything in any of those years");
        assertThat(gate("figurehead", "Sarah Orme", 1847).reasons())
                .as("she was working then, but the notes don't name her")
                .containsExactly("maker: Sarah Orme isn't one of the file's makers whom the notes mention");
        assertThat(gate("compass", "NOT_LISTED", 1999)).isInstanceOf(NoAnswer.class);

        // Wrong, and nothing in the makers file says so. A person has to read the facts before anything is printed.
        assertThat(gate("barograph", "Edith Varrick", 1880)).as("she only sold it").isInstanceOf(Passed.class);
        assertThat(gate("quilt", "Sarah Orme", 1854)).as("it was her sister, in 1872").isInstanceOf(Passed.class);
    }

    private Outcome<CheckedFacts> gate(String exhibit, String maker, int year) {
        return CheckedFacts.check(museum.exhibit(exhibit), museum.makers, facts(maker, year));
    }

    private Outcome<CheckedFacts> correctedTelescope(String maker, int year) {
        return CheckedFacts.check(museum.exhibit("telescope").withNotes(telescopeNotes("1802")), museum.makers,
                facts(maker, year));
    }

    @Test
    void aTextThatLosesTheMakerOrAddsAYearIsNotHandedOn() {
        museum.model.enqueueReply(EDITH)
                .enqueueReply("A compass by Thomas Varrick, 1866.").enqueueReply("A compass by Edith Varrick, 1866.")
                .enqueueReply("Edith Varrick made it in 1866, not in 1850.")
                .enqueueReply("Not in 1850: Edith Varrick made it in 1866.");

        ChainReport report = museum.pass(museum.record("compass"));

        assertThat(museum.lastMessage(3)).contains("it doesn't name the maker, Edith Varrick");
        assertThat(museum.lastMessage(4)).as("the audio text starts from the repaired label")
                .contains("Wall label:\nA compass by Edith Varrick, 1866.\n");
        assertThat(report.status()).isEqualTo(Status.STOPPED);
        assertThat(report.stoppedAt()).isEqualTo("AUDIO");
        assertThat(report.problems()).containsExactly("the facts don't have the number 1850");
        assertThat(report.texts()).as("no texts from a chain that stopped, not even the good label").isEmpty();
        assertThat(museum.calls()).as("nobody retells it for children").isEqualTo(5);
    }

    @Test
    void aStoppedChainCarriesOnFromTheStepThatFailed() {
        ChainRecord compass = museum.record("compass");
        museum.model.enqueueReply(THOMAS).enqueueReply(EDITH);

        ChainReport stopped = museum.pass(compass, 3, null);
        assertThat(stopped.stoppedAt()).isEqualTo("AUDIO");
        assertThat(stopped.problems()).containsExactly("the run has used its 3 model calls");

        ChainReport resumed = museum.pass(compass);

        assertThat(resumed.status()).isEqualTo(Status.DONE);
        assertThat(resumed.steps()).extracting(Step::name).containsExactly("FACTS", "LABEL", "AUDIO", "CHILDREN");
        assertThat(resumed.steps()).extracting(Step::reused).containsExactly(true, true, false, false);
        assertThat(resumed.steps().getFirst().repaired()).as("reused facts still say that they were repaired").isTrue();
        assertThat(museum.calls()).as("3, and then 2 more").isEqualTo(5);
    }

    @Test
    void correctedNotesRunAgainWhateverDependsOnThem() {
        ChainRecord telescope = museum.record("telescope");
        museum.model.enqueueReply(facts("Phoebe Rusk", 1812)).enqueueReply(facts("Phoebe Rusk", 1902));
        assertThat(museum.pass(telescope).stoppedAt()).as("no repair can mend a slip in the notes").isEqualTo("FACTS");

        museum.model.enqueueReply(facts("Phoebe Rusk", 1802));
        ChainReport corrected = museum.resumeWith(telescope, telescopeNotes("1802"));
        assertThat(corrected.status()).isEqualTo(Status.DONE);
        assertThat(corrected.texts().values()).hasSize(3).allMatch(text -> text.contains("1802"));

        int before = museum.calls();
        museum.model.enqueueReply(facts("Phoebe Rusk", 1802));
        ChainReport sameFacts = museum.resumeWith(telescope, telescopeNotes("1802", "The case is lost."));
        assertThat(sameFacts.steps()).extracting(Step::reused).as("new notes, same facts, same texts")
                .containsExactly(false, true, true, true);
        assertThat(museum.calls() - before).isEqualTo(1);

        museum.model.enqueueReply(facts("Phoebe Rusk", 1813)).enqueueReply(facts("Phoebe Rusk", 1902));
        ChainReport wrongAgain = museum.resumeWith(telescope, telescopeNotes("1813"));
        assertThat(wrongAgain.stoppedAt()).isEqualTo("FACTS");
        assertThat(wrongAgain.texts()).as("the texts that say 1802 aren't shown next to these notes").isEmpty();

        before = museum.calls();
        museum.model.enqueueReply(facts("Phoebe Rusk", 1813)).enqueueReply(facts("Phoebe Rusk", 1902));
        assertThat(museum.pass(telescope).stoppedAt()).isEqualTo("FACTS");
        assertThat(museum.lastMessage(before + 1)).as("the chain keeps its last notes").contains("in 1813")
                .doesNotContain("1812", "1802");
    }

    private static List<String> telescopeNotes(String year, String... more) {
        List<String> notes = new ArrayList<>(List.of("Phoebe Rusk's work, her mark is inside the tube.",
                "Her ledger has it in " + year + ", sold to a pilot.", "Eyepiece is by Collis & Son, 1902."));
        notes.addAll(List.of(more));
        return notes;
    }
}
