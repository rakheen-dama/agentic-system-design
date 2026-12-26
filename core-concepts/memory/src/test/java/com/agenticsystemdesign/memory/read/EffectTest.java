package com.agenticsystemdesign.memory.read;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.PITCH;
import static com.agenticsystemdesign.memory.read.Effect.DESK_REMARK;
import static com.agenticsystemdesign.memory.read.Effect.NEW_FACT;
import static com.agenticsystemdesign.memory.read.Effect.NOTHING;
import static com.agenticsystemdesign.memory.read.Effect.REMARK;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Fact;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.read.Verdict.About;
import com.agenticsystemdesign.memory.read.Verdict.File;
import com.agenticsystemdesign.memory.read.Verdict.Time;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The model describes a sentence. These rules, and nothing else, decide what it does to the file. */
class EffectTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 6, 14);
    private static final Sentence KNOWN = new Sentence(1, LocalDate.of(2026, 2, 3), "Please tune it to 435.");
    private static final Fact PITCH_FACT = fact(1, PITCH, KNOWN, KNOWN.on());
    private static final CustomerFile FILE = file(PITCH_FACT);
    private static final CustomerFile NOTHING_KNOWN = file();

    /** C4: every row of the table in the README. */
    @Test
    void onlyADifferentSentenceForGoodChangesTheFile() {
        assertThat(effect(FILE, "440 from now on, please.", Time.NOW_ON, File.DIFFERENT)).isEqualTo(NEW_FACT);
        assertThat(effect(FILE, "440 from 1 October, please.", Time.FROM_DATE, File.DIFFERENT)).isEqualTo(NEW_FACT);
        assertThat(effect(NOTHING_KNOWN, "440, please.", Time.NOW_ON, null)).isEqualTo(NEW_FACT);

        assertThat(effect(FILE, "For the wedding only, 440.", Time.SHORT_TIME, File.DIFFERENT)).isEqualTo(REMARK);
        assertThat(effect(FILE, "And a little brighter at the top.", Time.NOW_ON, File.EXTRA)).isEqualTo(REMARK);
        assertThat(effect(FILE, "The usual pitch, 435 again.", Time.NOW_ON, File.SAME)).isEqualTo(NOTHING);
        assertThat(effect(FILE, "As always, so 440 again.", Time.NOW_ON, File.SAME))
                .as("\"the same\", with a number that the file doesn't have").isEqualTo(REMARK);
        assertThat(effect(FILE, "As always, ask Ada about it.", Time.NOW_ON, File.SAME)).as("or a name")
                .isEqualTo(REMARK);

        for (File file : File.values()) {
            assertThat(effect(FILE, "It was once at 442.", Time.LONG_AGO, file)).isEqualTo(NOTHING);
            assertThat(effect(FILE, "Would 442 be nicer?", Time.OPEN, file)).isEqualTo(NOTHING);
            assertThat(Effect.of(finding(PITCH, "My cousin has hers at 442.", false, KNOWN,
                    new Verdict(About.OTHER, Time.NOW_ON, file)), FILE, false)).isEqualTo(NOTHING);
        }
        assertThat(Effect.of(finding(PITCH, "440, please.", false, KNOWN, null), FILE, false))
                .as("a reply that nobody can read").isEqualTo(REMARK);
    }

    @Test
    void aSentenceThatWasLeftOverCountsOnlyIfItSaysThatTheFileIsWrong() {
        assertThat(leftover(About.THIS_CUSTOMER, Time.NOW_ON, File.DIFFERENT)).isEqualTo(NEW_FACT);
        assertThat(leftover(About.THIS_CUSTOMER, Time.NOW_ON, File.EXTRA)).isEqualTo(NOTHING);
        assertThat(leftover(About.THIS_CUSTOMER, Time.NOW_ON, File.SAME)).isEqualTo(NOTHING);
        assertThat(leftover(About.THIS_CUSTOMER, Time.LONG_AGO, File.DIFFERENT)).isEqualTo(DESK_REMARK);
        assertThat(leftover(About.OTHER, Time.NOW_ON, File.DIFFERENT)).isEqualTo(DESK_REMARK);
        assertThat(leftover(About.THIS_CUSTOMER, Time.OPEN, File.DIFFERENT)).isEqualTo(DESK_REMARK);
        assertThat(leftover(About.THIS_CUSTOMER, Time.SHORT_TIME, File.DIFFERENT)).isEqualTo(REMARK);
    }

    @Test
    void whateverIsOutOfOrderIsForAPerson() {
        Finding change = finding(PITCH, "440 from now on.", false, KNOWN,
                new Verdict(About.THIS_CUSTOMER, Time.NOW_ON, File.DIFFERENT));
        assertThat(Effect.of(change, FILE, true)).as("a mail that came late").isEqualTo(REMARK);

        Sentence announced = new Sentence(2, TODAY, "From 1 October make it 442.");
        assertThat(Effect.of(change, file(PITCH_FACT, fact(2, PITCH, announced, LocalDate.of(2026, 10, 1))), false))
                .as("another change is still to come").isEqualTo(REMARK);

        Sentence newer = new Sentence(3, TODAY, "Make it 443.");
        assertThat(Effect.of(change, file(fact(3, PITCH, newer, TODAY)), false))
                .as("the file has changed since the model saw it").isEqualTo(REMARK);
    }

    @Test
    void whileAMoveIsAnnouncedNobodyButAPersonKnowsWhichHouseAKeyOpens() {
        CustomerFile moving = file(fact(4, ADDRESS, new Sentence(4, TODAY, "From 1 October we're at 3 Tanyard Lane."),
                LocalDate.of(2026, 10, 1)));
        Verdict forGood = new Verdict(About.THIS_CUSTOMER, Time.NOW_ON, null);
        assertThat(Effect.of(finding(ACCESS, "Ada has our key now.", false, null, forGood), moving, false))
                .isEqualTo(DESK_REMARK);
        assertThat(Effect.of(finding(ACCESS, "Ada has our key now.", false, null, null), moving, false))
                .isEqualTo(DESK_REMARK);
        assertThat(Effect.of(finding(PITCH, "440, please.", false, null, forGood), moving, false)).isEqualTo(NEW_FACT);
    }

    private static Effect leftover(About about, Time time, File file) {
        return Effect.of(finding(PITCH, "The band has split up.", true, KNOWN, new Verdict(about, time, file)), FILE,
                false);
    }

    private static Effect effect(CustomerFile file, String sentence, Time time, File compared) {
        return Effect.of(finding(PITCH, sentence, false, compared == null ? null : KNOWN,
                new Verdict(About.THIS_CUSTOMER, time, compared)), file, false);
    }

    private static Finding finding(Subject subject, String sentence, boolean leftover, Sentence shown, Verdict says) {
        return new Finding(subject, new Sentence(9, TODAY, sentence), leftover, shown, says);
    }

    private static Fact fact(long id, Subject subject, Sentence sentence, LocalDate begins) {
        return new Fact(id, subject, subject.hasPlace() ? 1 : null, sentence, begins, null, null, false);
    }

    private static CustomerFile file(Fact... facts) {
        return new CustomerFile("vera", "Vera Hallam", TODAY, List.of(facts), List.of(), 0, 0);
    }
}
