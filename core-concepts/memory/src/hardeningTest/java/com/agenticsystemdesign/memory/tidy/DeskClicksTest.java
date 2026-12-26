package com.agenticsystemdesign.memory.tidy;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static com.agenticsystemdesign.memory.file.Subject.ADDRESS;
import static com.agenticsystemdesign.memory.file.Subject.TIMES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.forget.ForgetPreview;
import com.agenticsystemdesign.memory.forget.ForgetPreview.Fate;
import com.agenticsystemdesign.memory.forget.Forgetting;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import com.agenticsystemdesign.memory.tidy.Desk.Pointer;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** What a click takes the place of, what it never does, and that taking it back leaves nothing of it. */
class DeskClicksTest extends WithDatabase {

    @Autowired private Desk desk;
    @Autowired private DeskList deskList;
    @Autowired private Forgetting forgetting;

    private final ReadingModel reads = new ReadingModel().changes(ADDRESS, "at 14 Cooper's Row")
            .changes(ACCESS, "under the flowerpot").announces(ADDRESS, "the piano is at 3 Tanyard Lane")
            .changes(ADDRESS, "it's 13 and not 31").changes(ADDRESS, "moved to 2 Sluice Lane")
            .changes(TIMES, "Mornings suit me").says(TIMES, "Fridays might", "THIS_CUSTOMER", "NOW_ON", "EXTRA")
            .announces(ACCESS, "the code will be 5521").announces(TIMES, "only Mondays")
            .says(ACCESS, "the baker has a key too", "THIS_CUSTOMER", "NOW_ON", "EXTRA");
    private String vera;

    @BeforeEach
    void veraIsAtCoopersRow() {
        vera = customer("Vera Hallam");
        tell(vera, "2026-02-03", "The piano is at 14 Cooper's Row. The key is under the flowerpot.", reads);
    }

    // ── Taking it back ───────────────────────────────────────────────

    @Test
    void aStrikeAlsoGivesTheRemarkBack() {
        tell(vera, "2026-02-04", "Mornings suit me best of all.", reads);
        tell(vera, "2026-06-03", "Fridays might also be possible for us.", reads);
        CustomerFile before = files.today(vera);
        desk.settle(remark(vera, TIMES, "Fridays"), fact(vera, TIMES, "Mornings"), null, null, null);
        assertThat(files.today(vera).remarks()).isEmpty();
        desk.strike(fact(vera, TIMES, "Fridays"));
        assertThat(files.today(vera)).as("as if nobody had clicked").isEqualTo(before);

        // Again, and now as a wrong address: the remark on the old subject comes back as well.
        desk.settle(remark(vera, TIMES, "Fridays"), fact(vera, ADDRESS, "Cooper"), ADDRESS, null, "NEW");
        desk.strike(fact(vera, ADDRESS, "Fridays"));
        assertThat(files.today(vera)).isEqualTo(before);

        desk.dismiss(remark(vera, TIMES, "Fridays"));
        desk.point(vera, new Pointer(TIMES, sentence(vera, "Fridays").id(), null, null));
        desk.strike(fact(vera, TIMES, "Fridays"));
        assertThat(files.today(vera).remarks()).as("somebody had said no before").isEmpty();
    }

    @Test
    void pointingAtASentenceSettlesItsRemark() {
        tell(vera, "2026-06-03", "By the way, the baker has a key too.", reads);
        desk.point(vera, new Pointer(ACCESS, sentence(vera, "baker").id(), null, "1"));
        assertThat(files.today(vera).remarks()).isEmpty();
        desk.strike(fact(vera, ACCESS, "baker"));
        assertThat(files.today(vera).remarks()).hasSize(1);
    }

    @Test
    void theSamePlaceTakesTheRemarksAlong() {
        tell(vera, "2026-05-01", "I gave you the wrong number, it's 13 and not 31.", reads);
        tell(vera, "2026-05-02", "Ada has the key now.", new ReadingModel().changes(ACCESS, "Ada has the key"));
        tell(vera, "2026-06-03", "By the way, the baker has a key too.", reads);
        assertThat(files.today(vera).print(false)).contains("the baker has a key too");
        desk.samePlace(fact(vera, ADDRESS, "13 and not 31"));
        assertThat(files.today(vera).print(false)).contains("the baker has a key too");
    }

    // ── What it takes the place of ───────────────────────────────────

    @Test
    void aNewHouseDoesNotSilentlyReplaceAnAnnouncedMove() {
        tell(vera, "2026-11-20", "From 10 January the piano is at 3 Tanyard Lane.", reads);
        tell(vera, "2026-11-25", "I gave you the wrong number, it's 13 and not 31.", reads);
        long remark = remark(vera, ADDRESS, "13 and not 31");
        long row = fact(vera, ADDRESS, "Cooper");
        CustomerFile before = files.today(vera);
        for (String from : new String[] {null, "2026-11-01", "2027-02-01"}) {
            assertThatThrownBy(() -> desk.settle(remark, row, null, from == null ? null : LocalDate.parse(from), "NEW"))
                    .isInstanceOf(Refused.class).hasMessageContaining("begins on 10 January 2027: strike that first");
        }
        assertThat(files.today(vera)).isEqualTo(before);

        desk.settle(remark, row, null, null, "1");
        assertThat(now(vera, ADDRESS, "2026-12-01")).as("the house she lives in has another number").contains("13");
        assertThat(now(vera, ACCESS, "2026-12-01")).contains("flowerpot");
        assertThat(now(vera, ADDRESS, "2027-01-10")).as("and she still moves").contains("Tanyard");
    }

    @Test
    void anOldSentenceDoesNotRewriteThePast() {
        tell(vera, "2026-03-01", "The barn at 5 Orchard Close is dry, too.", new ReadingModel());
        tell(vera, "2026-04-01", "We have moved to 2 Sluice Lane.", reads);
        desk.point(vera, new Pointer(ADDRESS, sentence(vera, "Orchard").id(), null, "NEW"));
        assertThat(now(vera, ADDRESS, "2026-03-31")).as("it was right then").contains("Cooper");
        assertThat(now(vera, ADDRESS, "2026-04-01")).contains("Orchard");

        tell(vera, "2026-05-01", "Perhaps only in the evenings, who knows.", new ReadingModel());
        tell(vera, "2026-06-01", "Mornings suit me best of all.", reads);
        desk.point(vera, new Pointer(TIMES, sentence(vera, "evenings").id(), null, null));
        assertThat(files.today(vera).now(TIMES).orElseThrow().begins()).isEqualTo("2026-06-01");
    }

    @Test
    void aForgottenDateIsNothingToWaitFor() {
        String bea = customer("Bea Lorne");
        tell(bea, "2026-11-20", "From 10 January the code will be 5521. From 10 January it is only Mondays for me.",
                reads);
        for (Subject subject : new Subject[] {ACCESS, TIMES}) {
            ForgetPreview preview = forgetting.preview(bea, subject);
            forgetting.confirm(bea, subject, preview.hash(), preview.ids(Fate.STAYS_UNLESS_YOU_REMOVE_IT));
        }
        clock.set("2026-12-01T11:00:00Z");
        tell(bea, "2026-12-01T10:30:00Z", "The key is with the baker, as of today. Any day is fine for me now.",
                new ReadingModel());
        desk.point(bea, new Pointer(ACCESS, sentence(bea, "baker").id(), null, "1"));
        desk.point(bea, new Pointer(TIMES, sentence(bea, "Any day").id(), null, null));
        assertThat(now(bea, ACCESS, "2026-12-01")).contains("baker");
        assertThat(now(bea, ACCESS, "2027-01-10")).contains("baker");
        assertThat(now(bea, TIMES, "2026-12-01")).contains("Any day");
    }

    // ── The same click twice ─────────────────────────────────────────

    @Test
    void theSameClickTwiceIsOneFact() {
        tell(vera, "2026-03-01", "Ada at number 9 has a spare one.", new ReadingModel());
        tell(vera, "2026-04-01", "We have moved to 2 Sluice Lane.", reads);
        tell(vera, "2026-05-01", "Thursdays would do, I suppose.", new ReadingModel());
        twice(new Pointer(ACCESS, sentence(vera, "Ada").id(), null, "1"));
        LocalDate sameDay = LocalDate.parse("2026-03-20"); // a neighbour may have the keys of both houses
        twice(new Pointer(ACCESS, sentence(vera, "Ada").id(), sameDay, "1"));
        twice(new Pointer(ACCESS, sentence(vera, "Ada").id(), sameDay, "2"));
        twice(new Pointer(ACCESS, sentence(vera, "Ada").id(), null, "2"));
        twice(new Pointer(TIMES, sentence(vera, "Thursdays").id(), null, null));
        twice(new Pointer(TIMES, sentence(vera, "Thursdays").id(), LocalDate.parse("2026-11-01"), null));
        twice(new Pointer(ADDRESS, sentence(vera, "Thursdays").id(), null, "NEW"));
        long second = fact(vera, ADDRESS, "Sluice");
        assertThatThrownBy(() -> desk.samePlace(second)).as("Ada from 20 March, twice at one house")
                .isInstanceOf(Refused.class).hasMessageContaining("on file for both places");
        desk.strike(fact(vera, ADDRESS, "Thursdays"));
        assertThat(now(vera, ACCESS, "2026-12-01")).as("one strike is enough").contains("Ada");
        twice(new Pointer(ADDRESS, sentence(vera, "Thursdays").id(), null, "NEW")); // struck, so it may come back
    }

    /** Said in March, and of use from April: with March as its first day, the second click would find a fact from April. */
    @Test
    void theFirstKeyOfALaterHouseIsOneFactToo() {
        tell(vera, "2026-03-01", "Ada at number 9 has a spare one.", new ReadingModel());
        tell(vera, "2026-04-01", "We have moved to 2 Sluice Lane.", reads);
        twice(new Pointer(ACCESS, sentence(vera, "Ada").id(), null, "2"));
    }

    private void twice(Pointer click) {
        desk.point(vera, click);
        CustomerFile once = files.today(vera);
        assertThatThrownBy(() -> desk.point(vera, click)).as(click.toString())
                .isInstanceOf(Refused.class).hasMessageContaining("that is on file already");
        assertThat(files.today(vera)).isEqualTo(once);
    }

    /** Mondays again: they are on file, and yet the file says Fridays. Whoever reads the refusal has to know why. */
    @Test
    void whatIsOnFileAlreadyNamesTheFactInItsWay() {
        tell(vera, "2026-06-01", "Fridays would do as well.", new ReadingModel());
        tell(vera, "2026-06-14", "Only Mondays from now on.", new ReadingModel().changes(TIMES, "Only Mondays"));
        long mondays = fact(vera, TIMES, "Mondays");
        Pointer again = new Pointer(TIMES, sentence(vera, "Mondays").id(), null, null);
        assertThatThrownBy(() -> desk.point(vera, again)).isInstanceOf(Refused.class)
                .hasMessage("nothing has changed: that is on file already, as fact " + mondays);

        long fridays = desk.point(vera, new Pointer(TIMES, sentence(vera, "Fridays").id(), null, null));
        assertThat(now(vera, TIMES, "2026-12-01")).contains("Fridays");
        assertThatThrownBy(() -> desk.point(vera, again)).isInstanceOf(Refused.class).hasMessage("nothing has changed: "
                + "that is on file already, as fact " + mondays + ". Fact " + fridays
                + " has taken its place: strike that first, if it is wrong");
        desk.strike(fridays);
        assertThat(now(vera, TIMES, "2026-12-01")).contains("Mondays");
    }

    @Test
    void aSentenceIsReadBeforeAnybodyPointsAtIt() {
        log.post(vera, log.time("2026-06-03"), "Ada has the key now.");
        long unread = sentence(vera, "Ada").id();
        assertThatThrownBy(() -> desk.point(vera, new Pointer(ACCESS, unread, null, "1"))).isInstanceOf(Refused.class)
                .hasMessageContaining("nobody has read");
        model.respondWith(new ReadingModel().changes(ACCESS, "Ada has the key"));
        reader.readAll(runs.start(), vera);
        assertThat(now(vera, ACCESS, "2026-12-01")).contains("Ada");
    }

    // ── What waits ───────────────────────────────────────────────────

    @Test
    void theKeyOfAStruckHouseWaitsAtTheDesk() {
        tell(vera, "2026-03-01", "Ada at number 9 has a spare one.", new ReadingModel());
        tell(vera, "2026-11-20", "From 10 January the piano is at 3 Tanyard Lane.", reads);
        desk.point(vera, new Pointer(ACCESS, sentence(vera, "Ada").id(), null, "2"));
        desk.strike(fact(vera, ADDRESS, "Tanyard"));
        assertThat(waiting()).as("a key that opens nothing, and nothing else would say so")
                .hasValueSatisfying(waiting -> assertThat(waiting.stranded()).singleElement().satisfies(key -> {
                    assertThat(key.place()).isEqualTo(2);
                    assertThat(key.sentence().text()).contains("Ada");
                    desk.strike(key.fact());
                }));
        assertThat(waiting()).as("one who isn't moving at all needs no key for it").isEmpty();
    }

    /** Filed for the wrong house, then for the right one. Struck off the first, it doesn't wait: it is the current key. */
    @Test
    void aKeyThatIsOnFileDoesNotWaitAtTheDeskAsWell() {
        tell(vera, "2026-06-03", "By the way, the baker has a key too.", reads);
        tell(vera, "2026-11-20", "From 10 January the piano is at 3 Tanyard Lane.", reads);
        desk.settle(remark(vera, ACCESS, "baker"), fact(vera, ACCESS, "flowerpot"), null, null, "2");
        desk.strike(fact(vera, ADDRESS, "Tanyard"));
        long current = desk.point(vera, new Pointer(ACCESS, sentence(vera, "baker").id(), null, "1"));
        desk.strike(waiting().orElseThrow().stranded().getFirst().fact());
        assertThat(now(vera, ACCESS, "2026-12-01")).contains("baker");
        assertThat(files.today(vera).remarks()).as("said, and not settled?").isEmpty();
        desk.strike(current);
        assertThat(files.today(vera).remarks()).as("now it is open again").hasSize(1);
    }

    private Optional<DeskList.Waiting> waiting() {
        return deskList.waiting().stream().filter(one -> one.customer().equals(vera)).findFirst();
    }
}
