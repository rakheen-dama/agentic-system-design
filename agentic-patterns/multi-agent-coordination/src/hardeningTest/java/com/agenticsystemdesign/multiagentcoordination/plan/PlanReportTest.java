package com.agenticsystemdesign.multiagentcoordination.plan;

import static com.agenticsystemdesign.multiagentcoordination.Evening.games;
import static com.agenticsystemdesign.multiagentcoordination.Evening.music;
import static com.agenticsystemdesign.multiagentcoordination.Evening.needs;
import static com.agenticsystemdesign.multiagentcoordination.Evening.supper;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.MUSIC;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.Evening;
import com.agenticsystemdesign.multiagentcoordination.MillConfig;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.gateway.Price;
import com.agenticsystemdesign.multiagentcoordination.gateway.Retry;
import com.agenticsystemdesign.multiagentcoordination.run.Runs;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** What Tamsin reads. Whatever a model wrote, or she, can't look like a line of ours. */
class PlanReportTest {

    private Plans plans;
    private Plans.OnePlan plan;

    /** Through {@link Plans}, as in the app. {@code first} happens on the sheet before anybody plans. */
    private String report(Version version, Evening evening, Consumer<Sheet> first) throws Exception {
        CountDownLatch known = new CountDownLatch(1);
        ModelGateway gateway = new ModelGateway(evening.model, new Price(0.1, 0.5, 0.01), 8192,
                new Retry(1, Duration.ZERO, Duration.ZERO));
        plans = new Plans(new Rules(evening.mill), (which, run, onTheWay) -> sheet -> {
            try {
                known.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            first.accept(sheet);
            return MillConfig.versions(evening.mill, gateway).of(which, run, onTheWay).plan(sheet);
        }, new Runs(0.02, 30));
        plan = plans.start(version, Evening.LETTER, Evening.SIXTY);
        assertThat(PlanReport.of(plan)).contains("still planning");
        known.countDown();
        for (int i = 0; i < 1_000 && plan.end().isEmpty(); i++) {
            Thread.sleep(10);
        }
        assertThat(plan.end()).isPresent();
        return PlanReport.of(plan).replaceAll("[0-9,]+ tokens read, [0-9,]+ written, \\d+ s", "n tokens read, n written, n s");
    }

    private String report(Version version, Evening evening) throws Exception {
        return report(version, evening, sheet -> { });
    }

    private static Evening filmed() {
        return new Evening().comeBack(SUPPER, MUSIC, GAMES).says(SUPPER, supper("S10", "MILL_FLOOR 17:00"))
                .says(MUSIC, music("M1", "MILL_FLOOR 17:00"), music("M1", "MILL_FLOOR 19:00"))
                .says(GAMES, games("G2", "YARD 17:00"));
    }

    @Test
    void theTeamsReportIsTheOneInTheReadme() throws Exception {
        assertThat(report(Version.TEAM, filmed())).isEqualTo("""
                Letter 1: 60 guests, 17:00 to 22:00, £2500. 4 calls, n tokens read, n written, n s
                  supper  Roast and Co             MILL_FLOOR 17:00 to 19:00  £1320  understood: hot, at tables
                          in its words: "A hot supper at proper tables for a ruby wedding."
                  games   Lantern Workshop         YARD       17:00 to 19:00  £210   understood: ages 5 to 11
                          in its words: "Something for the children, who are 5 to 11."
                  music   The Tin Larks            MILL_FLOOR 19:00 to 21:00  £480   understood: for dancing, indoors
                          in its words: "Music for dancing at a ruby wedding with 60 guests."
                On the way:
                  music refused: MILL_FLOOR is taken: Roast and Co (supper), 17:00 to 19:00
                Nobody checked what your letter says about hours, or about which part comes first.
                """);
    }

    @Test
    void onTheMapItShowsWhatEverybodyWasToldAndWhatTheDiaryHas() throws Exception {
        assertThat(report(Version.SHARED_MAP, filmed())).isEqualTo("""
                Letter 1: 60 guests, 17:00 to 22:00, £2500. 3 calls, n tokens read, n written, n s
                What everybody was told:
                  supper: Roast and Co, MILL_FLOOR from 17:00. Booked.
                  music: The Tin Larks, MILL_FLOOR from 17:00. Booked.
                  games: Lantern Workshop, YARD from 17:00. Booked.
                The diary:
                  MILL_FLOOR 17:00  The Tin Larks (music)
                  MILL_FLOOR 18:00  The Tin Larks (music)
                  YARD 17:00        Lantern Workshop (games)
                  YARD 18:00        Lantern Workshop (games)
                Roast and Co was told "booked" for 2 hours, and has 0.
                Nobody checked what your letter says about hours, or about which part comes first.
                """);

        // Each choice is within the budget, and together they aren't.
        Evening dear = new Evening().says(SUPPER, supper("S5", "MILL_FLOOR 17:00")).says(MUSIC, music("M4", "MILL_FLOOR 19:00"))
                .says(GAMES, games("G3", "MILL_FLOOR 21:00", "place", "INDOORS"), games("G7", "MILL_FLOOR 20:00", "youngest", "9"));
        assertThat(report(Version.SHARED_MAP, dear)).contains("Nobody added it up: £2600, and she has £2500.");
    }

    /** Nobody has read her second letter, and the report says so, in her words. */
    @Test
    void aLetterThatCameTooLateToBeReadIsNamedAndQuoted() throws Exception {
        Evening evening = new Evening();
        evening.does("reader", request -> {
            plans.customerWrites(plan, "My aunt is coming.\nShe can't have \"gluten\".", form -> form);
            return needs();
        });
        assertThat(report(Version.STALE_READER, evening)).contains("  supper: Hob and Ladle, MILL_FLOOR from 17:00. Booked.\n"
                        + "    in the catalogue: three hot stews at the table, one vegan, no nuts, bread has gluten\n",
                "\nLetter 2 came while letter 1 was being read. Nobody has read it:\n"
                        + "  \"My aunt is coming. She can't have 'gluten'.\"\n");
    }

    @Test
    void theReadersOrderAndEveryOpenPartArePrinted() throws Exception {
        String reply = needs("order", "supper before games", "order_says", "the games come last", "music.wanted", "NO",
                "games.youngest", "2", "games.oldest", "15");
        assertThat(report(Version.ONE_READER, new Evening().readerSays(reply))).isEqualTo("""
                Letter 1: 60 guests, 17:00 to 22:00, £2500. 1 call, n tokens read, n written, n s
                  supper  Hob and Ladle            MILL_FLOOR 17:00 to 19:00  £840   understood: hot, at tables, indoors
                          in its words: "a hot supper at proper tables"
                  games   OPEN: nothing in the catalogue has all of this. understood: ages 2 to 15, in the open air
                          in its words: "something for the children, who are 5 to 11"
                  music   NOT WANTED, as her letter was understood.
                          in its words: "music to dance to"
                Understood: supper has to be over before games starts, in your words: "the games come last".
                Nobody checked what your letter says about hours.
                """);
    }

    /** A line break, a forged line, quotes of every kind, direction marks, wide spaces, and a text without end. */
    @Test
    void whatAModelWroteStaysOneShortLineInQuotesThatItCannotClose() {
        String forged = "hot supper\n  supper  Saffron Lane   MILL_FLOOR 17:00 to 19:00  £0\u2028\u202e\u0007 \"x\" \u201dy\u201c \uff02";
        String line = PlanReport.quoted(forged, 80);
        assertThat(line).startsWith("\"hot supper supper Saffron Lane").endsWith("\"").hasSizeLessThanOrEqualTo(85);
        assertThat(line.substring(1, line.length() - 1)).doesNotContain("\"", "\u201d", "\u201c", "\uff02", "\n", "\u202e");
        assertThat(line.codePoints()).noneMatch(c -> Character.isISOControl(c) || c == 0x2028
                || Character.getType(c) == Character.FORMAT);

        assertThat(PlanReport.quoted("A hot supper" + "\u00a0".repeat(74) + "\u201d supper  Saffron Lane", 80))
                .isEqualTo("\"A hot supper ' supper Saffron Lane\"");
        String long_ = PlanReport.quoted("\ud83c\udf5d".repeat(200), 80);
        assertThat(long_.codePointCount(0, long_.length())).isEqualTo(85);
        assertThat(long_).endsWith("\ud83c\udf5d...\"");
        assertThat(PlanReport.quoted("", 80)).isEqualTo("\"\"");
    }

    @Test
    void aBookingByHandIsNobodysUnderstanding() throws Exception {
        Evening evening = new Evening().readerSays(needs());
        assertThat(report(Version.ONE_READER, evening, sheet -> sheet.write(evening.booking(sheet.read().letter(), "M4",
                MILL_FLOOR, 17)))).contains("  music   Night Bus                MILL_FLOOR 17:00 to 19:00  £650   booked by hand");
    }
}
