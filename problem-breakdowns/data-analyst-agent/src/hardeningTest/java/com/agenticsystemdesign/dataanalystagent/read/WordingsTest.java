package com.agenticsystemdesign.dataanalystagent.read;

import static com.agenticsystemdesign.dataanalystagent.support.Readers.ALL;
import static com.agenticsystemdesign.dataanalystagent.support.Readers.CINEMAS;
import static com.agenticsystemdesign.dataanalystagent.support.Readers.COAST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.agenticsystemdesign.dataanalystagent.support.Readers;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Which questions are answered at once, and what the others are offered. Many wordings are strangers' own. */
class WordingsTest {

    private final ScriptedModel model = new ScriptedModel();
    private final QuestionReader reader = Readers.reader(model, Readers.FILMS);

    @Test
    void everyAgreedSentenceIsAnsweredAtOnceWithAndWithoutWhatMayBeMissing() {
        int asked = 0;
        for (Figure figure : new Catalogue().figures()) {
            for (String sentence : figure.asked()) {
                for (String question : withAndWithout(sentence)) {
                    String filled = question.replace("{place}", "Ferry Road").replace("{film}", "Otters!")
                            .replace("{split}", "per cinema").replace("{when}", "last week");
                    String expected = figure.name() + " 6 Apr - 12 Apr"
                            + (question.contains("{place}") ? " at Ferry Road" : "")
                            + (question.contains("{film}") ? " for Otters!" : "")
                            + (question.contains("{split}") ? " by CINEMA" : "");
                    Outcome.Agreed agreed = (Outcome.Agreed) read(filled.toUpperCase(Locale.ROOT) + "?");
                    assertThat(told(agreed)).as(filled).isEqualTo("AT ONCE " + expected);
                    assertThat(((Agreement.Owner) agreed.reading().agreement()).sentence()).isEqualTo(question);
                    asked++;
                }
            }
        }
        assertThat(asked).isGreaterThan(100);
        assertThat(model.received()).as("no model is asked").isEmpty();
    }

    private static List<String> withAndWithout(String sentence) {
        int open = sentence.indexOf('[');
        if (open < 0) {
            return List.of(sentence.strip());
        }
        int close = sentence.indexOf(']');
        List<String> all = new ArrayList<>(withAndWithout(sentence.substring(0, open)
                + sentence.substring(open + 1, close) + sentence.substring(close + 1)));
        all.addAll(withAndWithout(sentence.substring(0, open) + sentence.substring(close + 2)));
        return all;
    }

    /** Written to fool the desk. Each got a wrong official figure from an earlier version, or was close to it. */
    @ParameterizedTest
    @ValueSource(strings = {
        "What are our takings going to be this month?", "How much are we going to take this week?",
        "What do takings need to be this month?", "How much do we want to take in April?",
        "What did we need to take last week?", "How much is Lantern Quay going to bring in this month?",
        "How many tickets do we want to sell in April?", "What refunds have we got to pay this month?",
        "How much does Ferry Road usually take on Saturday?", "What do we take on a typical Sunday?",
        "How much did people spend on drinks at the kiosk last week?", "How much did online bookings bring in last weekend?",
        "What did online booking customers pay last weekend?", "How much did we spend on snacks last month?",
        "What did we spend on food and drink for the kiosk in March?", "How much did we spend on tickets last month?",
        "How many people have we got on at Ferry Road on Saturday?",
        "What did we take at Ferry Road and in total last weekend?",
        "What were takings at the Coast, and everywhere, last week?",
        "Takings for Tidewell and all the cinemas last weekend",
        // dates that mean different days to different people
        "What did we take on the weekend of 15 March?", "What did we take on the weekend of 13 March?",
        "What did we take on the weekend of 14 and 16 March?",
        "What did we take in the week of 18 March?", "What did we take in the week of 15 March?",
        "What did we take in the week commencing 18 March?", "What did we take during the week?",
        "What did we take in the week?", "How much did we take in the past month?", "How much did we take in the past week?",
        "What did we take last Monday?", "What did we take over the last week?", "What did we take in March 25?",
        "Takings March 25", "Takings, March 25", "Takings for March 20",
        "Takings for the year", "What did we take last Saturday but one?", "What did we take every Saturday?",
        // a character that counts, and words around a name
        "Takings ≠ Ferry Road last week", "Takings last week (not Ferry Road)", "Takings - Ferry Road last week",
        "What did we take at non-Coast cinemas last week?", "Takings to Saturday", "Takings from 2 March",
        "Takings, not Ferry Road, last week", "Takings 学生 last week",
        // a list, or an average?
        "What did Lantern Quay take per day in March?", "Takings per day last week", "Takings per day by cinema last week",
        // a slot that the sentence doesn't have
        "How many orders did we have for Otters! last week?", "Takings by film last week",
        "How much did Otters! make at the box office by cinema last week?",
        "What did we take last weekend at Tidewell, all cinemas together?",
        // and one that the sentence needs
        "How much did take last week?", "How many tickets did sell last week?",
        "Takings at Ferry Road and Tidewell last week", "Takings by cinema by week in March"})
    void whatIsNotAnAgreedSentenceIsNeverAnsweredAtOnce(String question) {
        model.enqueueReply("{\"figures\": [\"takings\"]}");
        assertThat(read(question)).isInstanceOf(Outcome.Offered.class);
        assertThat(model.received()).hasSize(1);
    }

    /** One word more, at any place, and it isn't the sentence that somebody agreed to. */
    @Test
    void noWordCanHideInAnAgreedSentence() {
        model.respondWith(request -> ScriptedModel.reply("{\"figures\": [\"takings\"]}"));
        for (String sentence : List.of("what did we take last week", "how much did Ferry Road take on Saturday",
                "takings by cinema last weekend", "how many tickets did we sell for Otters! in March",
                "how much did we give back in refunds yesterday")) {
            assertThat(read(sentence)).isInstanceOf(Outcome.Agreed.class);
            String[] words = sentence.split(" ");
            for (String more : List.of("not", "until", "usually", "going to", "without", "to", "from", "each", "all",
                    "online", "no", "other", "≠", "to be")) {
                for (int i = 0; i <= words.length; i++) {
                    List<String> longer = new ArrayList<>(List.of(words));
                    longer.add(i, more);
                    assertThat(read(String.join(" ", longer))).as(String.join(" ", longer))
                            .isNotInstanceOf(Outcome.Agreed.class);
                }
            }
        }
    }

    @Test
    void aSentenceBelongsToOneFigureAndNeedsDates() {
        Figure takings = new Catalogue().figure("takings");
        for (String sentence : List.of("takings", "takings [{when}]")) {
            assertThatIllegalStateException().isThrownBy(() -> new Wordings(List.of(asked(takings, sentence))));
        }
        assertThatIllegalStateException().as("two owners").isThrownBy(() -> new Wordings(List.of(
                asked(takings, "money at {place} {when}"), asked(takings, "money for {film} {when}"))));
    }

    private static Figure asked(Figure figure, String sentence) {
        return new Figure(figure.name(), 1, "Finance", "", "", figure.unit(), figure.add(), List.of(), Optional.empty(),
                true, List.of(sentence));
    }

    /** What code finds by itself. In an agreed sentence nobody looks at it before the number is there. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            # places and films
            takings for the Coast cinemas last month please | takings 1 Mar - 31 Mar at Coast
            How did takings in the Coast region look last week? | takings 6 Apr - 12 Apr at Coast
            box office for otters last week | box_office 6 Apr - 12 Apr for Otters!
            Ferry Road's takings for Saturday, please. | takings 11 Apr at Ferry Road
            Millfold’s 'takings' for last week? | takings 6 Apr - 12 Apr at Millfold

            # groupings
            box office last weekend, one line per cinema | box_office 11 Apr - 12 Apr by CINEMA
            snack sales last week, split by site | snack_sales 6 Apr - 12 Apr by CINEMA
            refunds last month, cinema by cinema | refunds 1 Mar - 31 Mar by CINEMA
            What did we take each week in March? | takings 1 Mar - 31 Mar by WEEK
            What did each of the Coast cinemas take last week? | takings 6 Apr - 12 Apr at Coast by CINEMA
            Average ticket price per Coast cinema last week | average_ticket_price 6 Apr - 12 Apr at Coast by CINEMA
            Takings per open day by cinema in March | takings_per_open_day 1 Mar - 31 Mar by CINEMA
            Takings by region for February, please. | takings 1 Feb - 28 Feb by REGION
            Weekly takings for Inland from 2 February to 1 March, please | takings 2 Feb - 1 Mar at Inland by WEEK
            Number of orders by day at Gull Point last week, please. | orders 6 Apr - 12 Apr at Gull Point by DAY
            What did Lantern Quay take day by day in March? | takings 1 Mar - 31 Mar at Lantern Quay by DAY
            Daily takings at Tidewell last week | takings 6 Apr - 12 Apr at Tidewell by DAY
            Show me takings for each month this year. | takings 2 Jan - 13 Apr by MONTH
            What did we take last weekend, all cinemas together? | takings 11 Apr - 12 Apr

            # dates
            tickets sold on 14 Feb | tickets_sold 14 Feb
            Takings on March 2nd | takings 2 Mar
            Takings on March 25th | takings 25 Mar
            Takings on Wednesday March 25 | takings 25 Mar
            Takings on March 25 2026 | takings 25 Mar
            Takings on 25 March | takings 25 Mar
            Takings from March 20 to 25 | takings 20 Mar - 25 Mar
            Takings on Saturday 14 February? | takings 14 Feb
            Takings on Saturday 11 and Sunday 12 April | takings 11 Apr - 12 Apr
            tickets sold at Lantern Quay between 1 and 12 April | tickets_sold 1 Apr - 12 Apr at Lantern Quay
            Tickets sold for The Quiet Ferryman between 2 Feb and 15 March, week by week | tickets_sold 2 Feb - 15 Mar for The Quiet Ferryman by WEEK
            Takings from March 2 to 15 | takings 2 Mar - 15 Mar
            Box office for The Salt Road, 2 January to the end of February? | box_office 2 Jan - 28 Feb for The Salt Road
            Takings in January and February | takings 2 Jan - 28 Feb
            Takings for the week commencing 23 March? | takings 23 Mar - 29 Mar
            Takings in the week of Monday 16 March | takings 16 Mar - 22 Mar
            Snack sales on the weekend of 21 and 22 March | snack_sales 21 Mar - 22 Mar
            Snack sales on the weekend of 21 March | snack_sales 21 Mar - 22 Mar
            Takings at the weekend | takings 11 Apr - 12 Apr
            Takings since the start of the year | takings 2 Jan - 13 Apr
            Takings in the year to date | takings 2 Jan - 13 Apr
            Takings this month | takings 1 Apr - 13 Apr
            Takings this week so far | takings 13 Apr
            Takings on Tuesday | takings 7 Apr
            Takings on Monday | takings 13 Apr
            Takings last Saturday | takings 11 Apr
            Takings yesterday | takings 13 Apr
            Takings in April | takings 1 Apr - 13 Apr
            Takings from 1 to 20 April | takings 1 Apr - 13 Apr
            """)
    void namesGroupingsAndDatesAreFound(String question, String expected) {
        assertThat(told(read(question))).isEqualTo("AT ONCE " + expected);
    }

    /** What the offer leaves out stands in it, in whole runs of words, before anybody can click. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            What are our takings going to be this month? | takings | takings 1 Apr - 13 Apr without are,going to be
            How many student tickets did we sell in March? | tickets_sold | tickets_sold 1 Mar - 31 Mar without student,sell
            Which cinema did best last month? | takings | takings 1 Mar - 31 Mar by CINEMA without best
            Last month, how did Ferry Road do on snacks? | snack_sales | snack_sales 1 Mar - 31 Mar at Ferry Road without on snacks
            How many refunds last week? | refunds | refunds 6 Apr - 12 Apr without how many
            How many snack sales did we have last week? | snack_sales | snack_sales 6 Apr - 12 Apr without how many,have
            How much did we sell in tickets last week? | tickets_sold | tickets_sold 6 Apr - 12 Apr without how much did we sell in
            How many people have we got on at Ferry Road on Saturday? | tickets_sold | tickets_sold 11 Apr at Ferry Road without people have we got on
            How much did Lantern Quay make in March? | takings | takings 1 Mar - 31 Mar at Lantern Quay without make
            What did the rest of the cinemas make on snacks last week? | snack_sales | snack_sales 6 Apr - 12 Apr without rest of the cinemas make on snacks
            Takings to Saturday | takings | takings 11 Apr without to
            Takings on the weekend of 15 March | takings | takings 15 Mar without on the weekend
            What did we take last Monday? | takings | takings 13 Apr without take last
            What was our revenue last weekend? | takings box_office | takings 11 Apr - 12 Apr without revenue or box_office 11 Apr - 12 Apr without revenue
            What did Lantern Quay take per day in March? | takings | takings 1 Mar - 31 Mar at Lantern Quay without take per day
            Number of orders per day at Gull Point last week, please. | orders | orders 6 Apr - 12 Apr at Gull Point without number,per day
            Takings per day by cinema last week | takings | takings 6 Apr - 12 Apr by CINEMA without per day
            Takings at Ferry Road and Tidewell last week | takings | NONE
            Takings on 4 and 11 April | takings | takings 11 Apr without on 4
            Takings on Friday 14 February? | takings | takings 1 Feb - 28 Feb without on friday 14
            Takings by film last week | takings | NONE
            How is Ferry Road doing? | takings | ASK AGAIN
            How much did we take in the past month? | takings | ASK AGAIN
            What did we take over Easter? | takings | ASK AGAIN
            How many nachos did we get through last month? | | WRITE A QUERY
            What did we make in December? | takings | DECLINE
            """)
    void anythingElseIsShownBeforeThereIsANumber(String question, String picks, String expected) {
        model.enqueueReply("{\"figures\": ["
                + (picks == null ? "" : "\"" + picks.replace(" ", "\", \"") + "\"") + "]}");
        Outcome outcome = read(question);
        assertThat(told(outcome)).isEqualTo(expected);
        if (outcome instanceof Outcome.Offered offered && !offered.offers().isEmpty()) {
            assertThat(offered.offers().getLast().meaning()).as("none of these: a query").isEmpty();
        }
    }

    @Test
    void aReplyThatMakesNoSenseNamesNoFigure() {
        model.enqueueReply("takings, I think");
        Outcome.Offered offered = (Outcome.Offered) read("How did we do last week?");
        assertThat(offered.why()).isEqualTo("I can't tell which figure you mean.");
        assertThat(offered.offers()).singleElement().matches(offer -> offer.meaning().isEmpty());
    }

    /** £0.00 for Millfold would be a wrong number that looks right. */
    @Test
    void aPlaceOutOfSightIsDeclinedByNameBeforeTheModelIsAsked() {
        for (String hidden : List.of("Millfold", "Inland")) {
            for (String question : List.of("What did %s take last week?", "What did %s take online last week?",
                    "Takings at Tidewell and %s last week", "Takings at %s and Tidewell last week")) {
                assertThat(reader.understand(question.formatted(hidden), COAST, run())).as(question)
                        .isEqualTo(new Outcome.Decline("You can't see " + hidden + "."));
            }
        }
        assertThat(model.received()).isEmpty();

        assertThat(place("Takings last week", COAST).cinemas()).as("the heading names these")
                .isEqualTo(CINEMAS.subList(0, 4));
        assertThat(place("Takings at the Coast sites last week", ALL).cinemas()).isEqualTo(CINEMAS.subList(0, 4));
        assertThat(place("Takings at Tidewell last week", COAST).cinemas()).containsExactly(CINEMAS.get(2));
    }

    private Place place(String question, Sight sight) {
        return ((Outcome.Agreed) reader.understand(question, sight, run())).reading().meaning().place();
    }

    private Outcome read(String question) {
        return reader.understand(question, ALL, run());
    }

    private static Run run() {
        return new Run("test", 1, 1);
    }

    /** An outcome in one line. */
    private static String told(Outcome outcome) {
        return switch (outcome) {
            case Outcome.Agreed(Reading reading) -> "AT ONCE " + told(reading.meaning());
            case Outcome.Offered(String why, List<Offer> offers) -> offers.isEmpty() ? "ASK AGAIN"
                    : offers.size() == 1 ? "NONE" : offers.stream().filter(offer -> offer.meaning().isPresent())
                    .map(offer -> told(offer.meaning().get()) + (offer.leavesOut().isEmpty() ? ""
                            : " without " + String.join(",", offer.leavesOut()))).collect(Collectors.joining(" or "));
            case Outcome.OneOff() -> "WRITE A QUERY";
            case Outcome.Decline decline -> "DECLINE";
        };
    }

    private static String told(Meaning m) {
        return m.figure().name() + " " + told(m.period().from())
                + (m.period().days() == 1 ? "" : " - " + told(m.period().to()))
                + m.place().named().map(name -> " at " + name).orElse("")
                + m.film().map(film -> " for " + film).orElse("") + (m.split() == Split.NONE ? "" : " by " + m.split());
    }

    private static String told(LocalDate date) {
        return DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(date);
    }
}
