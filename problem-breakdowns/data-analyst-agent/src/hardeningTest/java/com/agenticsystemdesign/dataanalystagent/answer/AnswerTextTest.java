package com.agenticsystemdesign.dataanalystagent.answer;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.answer.AnswerText.Line;
import com.agenticsystemdesign.dataanalystagent.compile.Compiler;
import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.compile.Query;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.desk.Closure;
import com.agenticsystemdesign.dataanalystagent.desk.Closures;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gate.Column;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import com.agenticsystemdesign.dataanalystagent.support.Readers;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** What stands on the screen, for results that a question can really give. */
class AnswerTextTest {

    private final Wording wording = new Wording(
            new Calendar(LocalDate.of(2026, 4, 14), new Period(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 4, 13))));
    private final AnswerText answerText = new AnswerText(new Closures(List.of(new Closure("Lantern Quay",
            new Period(LocalDate.of(2026, 3, 9), LocalDate.of(2026, 3, 29)), "flood repairs"))), wording);

    /** "Takings for each day" reads like the list that somebody asked for. The offer has to say that it isn't. */
    @Test
    void anOfferSaysWhatTheFigureDoesThatNobodyAskedFor() {
        Reading average = reading("takings_per_open_day", "in March", Readers.ALL);
        assertThat(wording.offer(1, new Offer(UUID.randomUUID(), Optional.of(average.meaning()), List.of("busiest")),
                Readers.ALL)).isEqualTo("""
                  1. Takings per open day
                     LEAVES OUT   "busiest"
                     Works out    takings for each day a cinema was open (an average, not each day's takings: all of
                                  them divided by open days, where each cinema's open day counts as one)
                     For          all 8 cinemas, 1 to 31 March 2026
                """);
        assertThat(official("takings_per_open_day", "in March")).contains("an average, not each day's takings");
    }

    @Test
    void aLineSaysWhatItLacksAndOnlyFullOnesAreRanked() {
        assertThat(gaps("takings", "by cinema in March", "Lantern Quay", "Tidewell"))
                .containsExactly("closed for 21 of 31 days", "", "");
        assertThat(gaps("takings", "by region in March", "Coast", "Inland"))
                .containsExactly("Lantern Quay closed for 21 of 31 days", "", "");
        assertThat(gaps("takings", "by day 8 to 9 March", "2026-03-08", "2026-03-09"))
                .containsExactly("", "Lantern Quay closed for 1 of 1 days", "");
        assertThat(gaps("takings", "by day at Tidewell 8 to 9 March", "2026-03-08", "2026-03-09"))
                .as("another cinema's closure").containsExactly("", "", "");
        assertThat(gaps("takings", "by week 28 March to 5 April", "2026-03-23", "2026-03-30"))
                .containsExactly("2 of 7 days; Lantern Quay closed for 2 of 2 days", "", "");
        assertThat(gaps("takings", "by month 2 January to 31 March", "2026-01", "2026-02", "2026-03"))
                .containsExactly("30 of 31 days", "", "Lantern Quay closed for 21 of 31 days", "");

        assertThat(official("takings", "by cinema in March", "Lantern Quay", "Tidewell"))
                .contains("Not ranked: 1 of the 2 lines doesn't cover a full period.").doesNotContain("Lowest");
        assertThat(official("takings", "by cinema in February", "Lantern Quay", "Tidewell"))
                .contains("Highest: Tidewell, £2.00. Lowest: Lantern Quay, £1.00.").doesNotContain("Note");
        assertThat(official("box_office", "by film in February", "Otters!", "The Salt Road"))
                .contains("Not ranked: the films didn't all open on the same day.").doesNotContain("Lowest");
        assertThat(official("average_ticket_price", "by cinema in February", "Lantern Quay", "Tidewell"))
                .doesNotContain("Lowest", "ranked");
    }

    /** "Lowest: Ferry Road, £0.00" isn't true when two others had nothing either. */
    @Test
    void ofEqualLinesNoneIsTheLowest() {
        assertThat(ranked("0.00", "5.00", "0.00")).contains("Highest: Tidewell, £5.00.").doesNotContain("Lowest");
        assertThat(ranked("5.00", "0.00", "5.00")).contains("Lowest: Tidewell, £0.00.").doesNotContain("Highest");
        assertThat(ranked("5.00", "5.00", "5.00")).doesNotContain("Highest", "Lowest", "ranked");
    }

    private String ranked(String lanternQuay, String tidewell, String gullPoint) {
        Table table = table(List.of(List.of("Lantern Quay", new BigDecimal(lanternQuay)),
                List.of("Tidewell", new BigDecimal(tidewell)), List.of("Gull Point", new BigDecimal(gullPoint)),
                Arrays.asList(null, BigDecimal.TEN)));
        return answerText.of(result(new Compiler().compile(reading("refunds", "by cinema last week", Readers.ALL)), table),
                Readers.ALL);
    }

    @Test
    void anAverageOfNothingIsNoNumber() {
        Reading reading = reading("average_ticket_price", "at Lantern Quay on 15 March", Readers.ALL);
        Table nothing = table(List.of(Collections.singletonList(null)));
        assertThat(answerText.of(result(new Compiler().compile(reading), nothing), Readers.ALL))
                .contains("\n             none\n");
    }

    /** A model writes the SQL and the names of its columns, and either could try to look like an agreed figure. */
    @Test
    void nothingInAOneOffAnswerCanStandWhereTheLabelStands() {
        String forged = "x\nOFFICIAL   Takings\u2028OFFICIAL" + "£99,999.00".repeat(30) + "\u001b[2K";
        Table table = new Table(List.of(new Column(forged, "text")), List.of(List.of(forged)), false);
        String text = answerText.of(result(new OneOffQuery("SELECT '" + forged + "'"), table), Readers.COAST);

        assertThat(text).startsWith("NOT AN AGREED FIGURE, asked with access to the 4 cinemas you can see: Gull Point, ")
                .doesNotContain("\u001b", "\u2028");
        assertThat(text.lines().skip(1))
                .allMatch(line -> line.startsWith("SQL        ") || line.startsWith(" ".repeat(11)));
        assertThat(text.lines()).allMatch(line -> line.length() <= 100);
    }

    @Test
    void aLongOneOffAnswerIsCutAndSaysSo() {
        List<List<Object>> rows = IntStream.range(0, 25).mapToObj(i -> List.<Object>of(i)).toList();
        List<Column> columns = List.of(new Column("n", "int4"));
        assertThat(answerText.of(result(new OneOffQuery("SELECT 1"), new Table(columns, rows, false)), Readers.ALL))
                .contains("             19\n           ... and 5 more rows\n").doesNotContain("             20\n");
        assertThat(answerText.of(result(new OneOffQuery("SELECT 1"), new Table(columns, rows, true)), Readers.ALL))
                .contains("... and many more rows");
    }

    @Test
    void theHeadingNamesWhatWasSummedWithinAHundredColumns() {
        String coast = answerText.of(result(new Compiler().compile(reading("takings", "by cinema in March",
                Readers.COAST)), table(rows("Gull Point", "Tidewell"))), Readers.COAST);
        assertThat(coast.lines()).allMatch(line -> line.length() <= 100);
        assertThat(coast).startsWith("OFFICIAL   Takings by cinema, the 4 cinemas you can see: Gull Point,");
        assertThat(official("takings", "by day at Coast in March", "2026-03-01", "2026-03-02"))
                .startsWith("OFFICIAL   Takings by day, the 4 Coast cinemas, 1 to 31 March 2026\n");
        assertThat(official("takings", "by month in April", "2026-04")).as("the days with data, not the month")
                .startsWith("OFFICIAL   Takings by month, all 8 cinemas, 1 to 13 April 2026 (the data ends there)\n");
    }

    /** The gaps of each line, the total's last. */
    private List<String> gaps(String figure, String question, String... keys) {
        return answerText.lines(reading(figure, question, Readers.ALL).meaning(), table(rows(keys))).stream().map(Line::gaps)
                .toList();
    }

    private String official(String figure, String question, String... keys) {
        return answerText.of(result(new Compiler().compile(reading(figure, question, Readers.ALL)), table(rows(keys))),
                Readers.ALL);
    }

    private static Reading reading(String figure, String question, Sight sight) {
        return Readers.agreed(Readers.reader(new ScriptedModel(), Readers.FILMS), figure, question, sight);
    }

    /** 1, 2, 3 ... for the keys, and then a total. */
    private static List<List<Object>> rows(String... keys) {
        return IntStream.rangeClosed(0, keys.length).mapToObj(i -> Arrays.<Object>asList(
                i == keys.length ? null : keys[i], new BigDecimal(i + 1))).toList();
    }

    private static Table table(List<List<Object>> rows) {
        return new Table(List.of(new Column("figure", "numeric")), rows, false);
    }

    private static SavedResult result(Query query, Table table) {
        return new SavedResult(UUID.randomUUID(), UUID.randomUUID(), Login.ALL, query, table,
                LocalDate.of(2026, 4, 13), Instant.now());
    }
}
