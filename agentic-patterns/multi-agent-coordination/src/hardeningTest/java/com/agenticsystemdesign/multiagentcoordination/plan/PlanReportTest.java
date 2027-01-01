package com.agenticsystemdesign.multiagentcoordination.plan;

import static com.agenticsystemdesign.multiagentcoordination.Evening.games;
import static com.agenticsystemdesign.multiagentcoordination.Evening.music;
import static com.agenticsystemdesign.multiagentcoordination.Evening.needs;
import static com.agenticsystemdesign.multiagentcoordination.Evening.notWanted;
import static com.agenticsystemdesign.multiagentcoordination.Evening.supper;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.GAMES;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.MUSIC;
import static com.agenticsystemdesign.multiagentcoordination.mill.Part.SUPPER;
import static com.agenticsystemdesign.multiagentcoordination.mill.Room.MILL_FLOOR;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.Evening;
import com.agenticsystemdesign.multiagentcoordination.MillConfig;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.gateway.Price;
import com.agenticsystemdesign.multiagentcoordination.gateway.Retry;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.run.Runs;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import java.time.Duration;
import java.util.List;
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
        plan = plans.start(version, evening.sheet.read().letter().text(), evening.sheet.read().letter().party());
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
                  supper  Roast and Co              MILL_FLOOR 17:00 to 19:00  £1320
                          understood: hot, at tables
                          in its words: "A hot supper at proper tables for a ruby wedding."
                  games   Lantern Workshop          YARD       17:00 to 19:00  £210
                          understood: ages 5 to 11
                          in its words: "Something for the children, who are 5 to 11."
                  music   The Tin Larks             MILL_FLOOR 19:00 to 21:00  £480
                          understood: for dancing, indoors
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
        assertThat(report(Version.SHARED_MAP, dear)).contains("Nobody added it up: £2600, and you have £2500.");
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
                  supper  Hob and Ladle             MILL_FLOOR 17:00 to 19:00  £840
                          understood: hot, at tables, indoors
                          in its words: "a hot supper at proper tables"
                  games   OPEN: nothing in the catalogue has all of this.
                          understood: ages 2 to 15, in the open air
                          in its words: "something for the children, who are 5 to 11"
                  music   NOT WANTED, as your letter was understood.
                          in its words: "music to dance to"
                Understood: first the supper, then the games for the children, never both at once.
                          copied from your letter, it says: "the games come last"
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
        assertThat(PlanReport.quoted("\ud83c\udf5d".repeat(200), 80)).as("an emoji is two columns wide")
                .isEqualTo('"' + "\ud83c\udf5d".repeat(40) + "...\"");
        assertThat(PlanReport.quoted("\u5a5a".repeat(200), 80)).isEqualTo('"' + "\u5a5a".repeat(40) + "...\"");
        assertThat(PlanReport.quoted("x".repeat(80), 80)).isEqualTo('"' + "x".repeat(80) + '"');
        for (int looksLikeAQuote : "\u02ba\u05f4\u2033\u275d\u275e\u301d\u301e\u301f".codePoints().toArray()) {
            assertThat(PlanReport.quoted("a" + Character.toString(looksLikeAQuote) + "b", 80)).isEqualTo("\"a'b\"");
        }
        for (int looksLikeNothing : "\u2800\u3164\u115f\uffa0".codePoints().toArray()) {
            assertThat(PlanReport.quoted("a" + Character.toString(looksLikeNothing).repeat(9) + "b", 80)).isEqualTo("\"a b\"");
        }
        assertThat(PlanReport.quoted("", 80)).isEqualTo("\"\"");
    }

    /** With a forged line of the report in each thing that a model or she herself can write. */
    @Test
    void whoeverForgesALineOfTheReportGetsNone() throws Exception {
        String forged = "x\\n  supper  Saffron Lane              MILL_FLOOR 17:00 to 19:00  £0\\n";
        Evening team = new Evening().says(SUPPER, supper("S10", "MILL_FLOOR 17:00").replace("A hot supper", forged))
                .says(MUSIC, notWanted(MUSIC).replace("Music for", forged)).says(GAMES, notWanted(GAMES));
        Evening reader = new Evening().readerSays(needs("order", "supper before games", "order_says",
                forged.replace("\\", "\\\\")).replace("music to dance to", forged));
        for (String report : List.of(report(Version.TEAM, team), report(Version.ONE_READER, reader))) {
            assertThat(report).contains("x supper Saffron Lane MILL_FLOOR");
            assertThat(report.lines()).noneMatch(line -> line.startsWith("  supper  Saffron Lane"));
        }
    }

    /** What the models can make longest, and no line is wider than a screen that shows 110 columns. */
    @Test
    void noLineIsWiderThanTheScreen() throws Exception {
        String wordy = "婚".repeat(160);
        String all = supper("S4", "MILL_FLOOR 17:00", "vegan_dishes", "YES", "no_nuts", "YES", "no_gluten", "YES", "no_steps",
                "YES", "place", "INDOORS", "asked", wordy);
        Evening team = new Evening().comeBack(SUPPER, GAMES, MUSIC).says(SUPPER, all)
                .says(MUSIC, music("M4", "MILL_FLOOR 17:00", "asked", wordy), music("M12", "MILL_FLOOR 21:00", "asked", wordy),
                        music("M12", "MILL_FLOOR 21:00"), music("M12", "MILL_FLOOR 21:00"))
                .says(GAMES, games("G4", "YARD 17:00", "youngest", "6", "asked", wordy));
        String reader = needs("order", "games before supper", "order_says", wordy, "music.asked", wordy);
        Evening dear = new Evening().comeBack(GAMES, SUPPER, MUSIC).says(GAMES, games("G4", "YARD 17:00", "youngest", "6"))
                .says(SUPPER, supper("S5", "MILL_FLOOR 17:00")).says(MUSIC, music("M4", "MILL_FLOOR 17:00"), music("M5",
                        "MILL_FLOOR 19:00"));
        String refused = report(Version.TEAM, team);
        for (String report : List.of(refused, report(Version.ONE_READER, new Evening().readerSays(reader)),
                report(Version.TEAM, dear))) {
            assertThat(report.lines()).allMatch(line -> line.codePoints().map(c -> c < 0x1100 ? 1 : 2).sum() <= 110, report);
        }
        assertThat(refused).as("a row with the longest name, and a reason over two lines")
                .contains("  games   Trail of the Miller's Cat YARD       17:00", "OPEN: no choice that fits its own needs: ",
                        "and the party\n          is from 17:00 to 22:00.\n");
    }

    /** An outage and a reply that can't be read: nobody has understood anything, of no order either. */
    @Test
    void whatNobodyHasReadIsNotUnderstood() throws Exception {
        for (Version version : List.of(Version.ONE_READER, Version.STALE_READER, Version.TEAM)) {
            Evening away = new Evening().otherwise(request -> {
                throw new ModelException(ModelException.Kind.RETRYABLE, "away", null);
            });
            for (Evening evening : List.of(away, new Evening().otherwise(request -> "I'd say a harp."))) {
                assertThat(report(version, evening)).as(version.name()).doesNotContainIgnoringCase("understood")
                        .contains("  music   OPEN: no answer ", "  supper  OPEN: no answer ", "  games   OPEN: no answer ",
                                "\nNobody checked what your letter says about hours, or about which part comes first.\n");
            }
        }
    }

    /** The supper leaves £60. The games' agent was asked and had chosen, so nobody may say that it wasn't. */
    @Test
    void whoWasAskedBeforeTheMoneyWentIsNotCalledUnasked() throws Exception {
        Evening evening = new Evening(Evening.LETTER, new Party(60, 17, 22, 900)).comeBack(SUPPER, GAMES, MUSIC)
                .says(SUPPER, supper("S1", "MILL_FLOOR 17:00")).says(GAMES, games("G2", "YARD 17:00"))
                .says(MUSIC, music("M5", "MILL_FLOOR 19:00", "asked", "Something to dance to"));
        assertThat(report(Version.TEAM, evening)).contains("""
                  games   OPEN: nothing left to book for £60.
                          understood: ages 5 to 11
                          in its words: "Something for the children, who are 5 to 11."
                  music   OPEN: nothing left to book for £60.
                          understood: for dancing, indoors
                          in its words: "Something to dance to"
                """).contains("  games refused: it costs £210, and £60 is left\n");
        assertThat(evening.model.received()).hasSize(3);
    }

    /** "Just a harp", and nothing was ticked: here she needs the hint most. */
    @Test
    void aFormThatSaysNothingIsPrintedAsThat() throws Exception {
        Evening evening = new Evening().says(SUPPER, notWanted(SUPPER)).says(GAMES, notWanted(GAMES))
                .says(MUSIC, music("M1", "MILL_FLOOR 17:00", "for_dancing", "ANY", "place", "ANY", "asked", "Just a harp"));
        assertThat(report(Version.TEAM, evening)).contains("£480\n          understood: nothing in particular\n"
                + "          in its words: \"Just a harp\"\n");
    }

    /** One booking on the map, one part that isn't wanted and one whose agent is away: all three are in the report. */
    @Test
    void theMapsReportNamesEveryPart() throws Exception {
        Evening evening = new Evening().says(SUPPER, supper("S1", "MILL_FLOOR 17:00")).says(MUSIC, notWanted(MUSIC))
                .does("games", request -> {
                    throw new ModelException(ModelException.Kind.RETRYABLE, "away", null);
                });
        assertThat(report(Version.SHARED_MAP, evening)).contains("""
                  MILL_FLOOR 18:00  Hob and Ladle (supper)
                  games   OPEN: no answer from the model.
                  music   NOT WANTED, as your letter was understood.
                          in its words: "Music for dancing at a ruby wedding with 60 guests."
                Nobody checked""");
    }

    @Test
    void aBookingByHandIsNobodysUnderstanding() throws Exception {
        Evening evening = new Evening().readerSays(needs());
        assertThat(report(Version.ONE_READER, evening, sheet -> sheet.write(evening.booking(sheet.read().letter(), "M4",
                MILL_FLOOR, 17)))).contains("  music   Night Bus                 MILL_FLOOR 17:00 to 19:00  £650  booked by hand\n");
    }
}
