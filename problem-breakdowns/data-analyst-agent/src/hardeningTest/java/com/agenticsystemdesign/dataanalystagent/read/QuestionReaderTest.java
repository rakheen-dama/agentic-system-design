package com.agenticsystemdesign.dataanalystagent.read;

import static com.agenticsystemdesign.dataanalystagent.support.Readers.ALL;
import static com.agenticsystemdesign.dataanalystagent.support.Readers.CINEMAS;
import static com.agenticsystemdesign.dataanalystagent.support.Readers.COAST;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.agenticsystemdesign.dataanalystagent.support.Readers;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What becomes of a question, given the figure that the model picks. Many wordings are strangers' own. */
class QuestionReaderTest {

    private final ScriptedModel model = new ScriptedModel();
    private final QuestionReader reader = Readers.reader(model, Readers.FILMS);

    /** The pick is empty where the question uses a figure's own name, and "none" where the model finds no figure. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            # the figure: by its own name, by the model's pick, or not at all
            What were our takings on Sunday? | | takings 12 Apr
            how much did we make yesterday? | takings | takings 13 Apr
            What were takings and refunds last week? | takings | ASK takings without refunds
            How many nachos did we get through last month? | none | WRITE A QUERY
            Snack money from families last weekend, so orders with a child ticket? | snack_sales orders | ASK snack_sales without from,families,orders,with,child,ticket or orders without snack,money,from,families,with,child,ticket
            How did Highcombe do last week? | takings_per_open_day | ASK takings_per_open_day
            How much did people spend on drinks at Gull Point last week? | snack_sales | ASK snack_sales without drinks
            What did people spend on food and drink last weekend? | snack_sales | snack_sales 11 Apr - 12 Apr
            what was a ticket going for on average for The Salt Road in February | average_ticket_price | average_ticket_price 1 Feb - 28 Feb for The Salt Road
            On a day when the doors are open, what does Lantern Quay usually bring in? Looking at March. | takings_per_open_day | takings_per_open_day 1 Mar - 31 Mar at Lantern Quay

            # a word that nothing explains asks, whatever it is
            How many student tickets did we sell in March? | tickets_sold | ASK tickets_sold without student
            How were the matinees at Old Granary last month, ticket numbers wise? | tickets_sold | ASK tickets_sold without matinees,wise
            How many tickets did we sell for each show last week? | tickets_sold | ASK tickets_sold without each,show
            How many tickets did we sell on the doors last weekend? | tickets_sold | ASK tickets_sold without doors
            What did we take everywhere but Ferry Road last week? | takings | ASK takings without but
            What were our takings in the morning yesterday? | | ASK takings without morning
            Did we take £500 last week? | takings | ASK takings without £500
            How much did café customers take last week? | takings | ASK takings without café,customers
            What did 学生 take last week? | takings | ASK takings without 学生
            What was our revenue last weekend? | takings | ASK takings without revenue or box_office without revenue
            Show me takings for each month this year. | | takings 2 Jan - 13 Apr by MONTH
            What’s Millfold’s 'takings' for last week? | | takings 6 Apr - 12 Apr at Millfold

            # places and films
            takings for the Coast cinemas last month please | | takings 1 Mar - 31 Mar at Coast
            How did takings in the Coast region look last week? | | takings 6 Apr - 12 Apr at Coast
            Takings at Ferry Road and Tidewell last week | | ASK
            box office for otters last week | | box_office 6 Apr - 12 Apr for Otters!
            Box office for Otters! and The Salt Road last week | | ASK
            What did Otters! take last week? | takings | ASK
            Takings by film last week | | ASK
            Takings for last Ferry Road weekend | | ASK takings without last,weekend
            How much did The Salt Rood make on tickets last week? | box_office | ASK box_office without salt,rood

            # groupings
            What did every one of our cinemas take last week? | takings | takings 6 Apr - 12 Apr by CINEMA
            How much does each visitor spend on snacks at each site this month? | snacks_per_ticket | snacks_per_ticket 1 Apr - 13 Apr by CINEMA
            box office last weekend, one line per cinema | | box_office 11 Apr - 12 Apr by CINEMA
            kiosk money last week, split by site | snack_sales | snack_sales 6 Apr - 12 Apr by CINEMA
            how much money did we have to give back to people last month, cinema by cinema | refunds | refunds 1 Mar - 31 Mar by CINEMA
            What did each of the cinemas take last week? | takings | takings 6 Apr - 12 Apr by CINEMA
            What did each of the Coast cinemas take last week? | takings | takings 6 Apr - 12 Apr at Coast by CINEMA
            Average ticket price per Coast cinema last week | | average_ticket_price 6 Apr - 12 Apr at Coast by CINEMA
            Takings by region for February, please. | | takings 1 Feb - 28 Feb by REGION
            Weekly takings for Inland from 2 February to 1 March, please | | takings 2 Feb - 1 Mar at Inland by WEEK
            Number of orders per day at Gull Point last week, please. | orders | orders 6 Apr - 12 Apr at Gull Point by DAY
            Takings by cinema by week in March | | ASK
            Which film sold the most tickets last week? | tickets_sold | ASK tickets_sold without most

            # small words that say nothing here, because of the words beside them
            Could you show me takings across the whole group last week? | | takings 6 Apr - 12 Apr
            How many orders were there last week? | orders | orders 6 Apr - 12 Apr
            What went through the till last week? | takings | takings 6 Apr - 12 Apr
            What did we hand back to Ferry Road last week? | refunds | refunds 6 Apr - 12 Apr at Ferry Road
            What did takings come to over the last week? | | takings 6 Apr - 12 Apr
            What did we take last weekend, all cinemas together? | takings | takings 11 Apr - 12 Apr

            # dates
            how many tickets went on 14 Feb? | tickets_sold | tickets_sold 14 Feb
            Takings on March 2nd | | takings 2 Mar
            Takings on Saturday 14 February? | | takings 14 Feb
            Takings on Friday 14 February? | | ASK takings without friday,14
            Takings on Saturday 11 and Sunday 12 April | | takings 11 Apr - 12 Apr
            tickets sold at Lantern Quay between 1 and 12 April | tickets_sold | tickets_sold 1 Apr - 12 Apr at Lantern Quay
            Seats sold for The Quiet Ferryman between 2 Feb and 15 March, week by week | tickets_sold | tickets_sold 2 Feb - 15 Mar for The Quiet Ferryman by WEEK
            Takings from March 2 to 15 | | takings 2 Mar - 15 Mar
            Ticket money for The Salt Road, 2 January to the end of February? | box_office | box_office 2 Jan - 28 Feb for The Salt Road
            Takings in January and February | | takings 2 Jan - 28 Feb
            Takings in January and March | | ASK
            Takings on 4 and 11 April | | ASK takings without 4
            Takings on 31 February | | ASK takings without 31
            Takings from 12 to 6 April | | ASK takings without from,12,until
            Money in across the group for the week commencing 23 March? | takings | takings 23 Mar - 29 Mar
            What did we take across the week of 16 March? | takings | takings 16 Mar - 22 Mar
            What snack money did Lantern Quay take on the weekend of 21 and 22 March? | snack_sales | snack_sales 21 Mar - 22 Mar at Lantern Quay
            Takings since the start of the year | | takings 2 Jan - 13 Apr
            Takings this month | | takings 1 Apr - 13 Apr
            Takings this week so far | | takings 13 Apr
            Takings on Tuesday | | takings 7 Apr
            What do we take every Saturday? | takings | ASK takings without every,saturday
            Takings in April | | takings 1 Apr - 13 Apr
            What did we take in December? | takings | DECLINE
            What did we take today? | takings | DECLINE
            Takings in December and January | | DECLINE
            Takings from 1 to 20 April | | takings 1 Apr - 13 Apr
            How do takings this March compare with March 2025? | | ASK takings without this,compare,with,march,2025
            What did we take over Easter? | takings | ASK takings without over,easter
            what's the box office for Ferry Road? | | ASK FOR DATES box_office
            """)
    void everyWordOfAQuestionIsReadOrAskedAbout(String question, String pick, String expected) {
        if (pick != null) {
            pick(pick.equals("none") ? "" : "\"" + pick.replace(" ", "\", \"") + "\"");
        }
        assertThat(told(reader.read(question, ALL, run()))).isEqualTo(expected);
        assertThat(model.received()).hasSize(pick == null ? 0 : 1);
    }

    /** One question for each word that looks harmless and isn't: it changes which sales count, or how, or beside what. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            # the ends of a period
            from     | takings      | Takings from 2 March
            since    | takings      | Takings since 2 March
            starting | takings      | Takings starting 2 March
            until    | takings      | Takings until Saturday
            until    | takings      | Takings till Saturday
            until    | takings      | Takings till the 2nd of March
            until    | takings      | Takings to 2 March
            end      | takings      | Takings to the end of March
            up       | takings      | Takings up to 12 March
            until    | takings      | What did we take through Saturday?
            by       | takings      | What had we taken by Saturday?
            before   | takings      | What did we take before 2 March?
            after    | takings      | What did we take after 2 March?
            now      | takings      | Takings, March to now
            over     | takings      | How much did takings go over last week?
            this     | takings      | What did we take this Saturday?
            # which sales
            again    | tickets_sold | How many people came again last week?
            also     | tickets_sold | How many people also bought a ticket last week?
            just     | tickets_sold | How many people bought just a ticket last week?
            one      | tickets_sold | How many people bought one ticket last week?
            together | tickets_sold | How many tickets were bought together last week?
            group    | tickets_sold | How many group tickets did we sell last week?
            company  | orders       | How many company orders did we have last week?
            lads     | tickets_sold | How many lads bought tickets last week?
            team     | tickets_sold | How many tickets did the team sell last week?
            out      | tickets_sold | How many tickets sold out last week?
            like     | takings      | What did cinemas like Ferry Road take last week?
            cinema   | takings      | What did the cinema take last week?
            site     | takings      | What did the site take last week?
            film     | box_office   | What did the film make at the box office last week?
            my       | takings      | What did my cinemas take last week?
            here     | takings      | What did we take here last week?
            there    | takings      | What did we take there last week?
            it       | box_office   | How much did it make on tickets last week?
            its      | takings      | What were its takings last week?
            that     | box_office   | How much did that make on tickets last week?
            them     | takings      | What did we take on them last week?
            they     | takings      | What did they take last week?
            these    | takings      | What did these cinemas take last week?
            those    | takings      | What did those cinemas take last week?
            rest     | snack_sales  | What did the rest of the cinemas make on snacks last week?
            # how they are grouped
            each     | takings      | What did the cinemas take each last week?
            every    | takings      | What did we take every Saturday?
            each     | snack_sales  | What did the cinemas make each on snacks last week?
            each     | snacks_per_ticket | How much went on snacks in the cinemas, each, last week?
            separate | takings      | What did our cinemas take last week, separate please?
            totals   | takings      | What were the takings totals for our cinemas last week?
            which    | refunds      | Which customers had refunds last week?
            who      | tickets_sold | Who sold tickets last week?
            sort     | tickets_sold | What sort of tickets did we sell last week?
            customer | takings      | What did a customer bring in last week?
            # what is counted, or whether it happened
            many     | refunds      | How many refunds did we give last week?
            number   | refunds      | What was the number of refunds last week?
            numbers  | refunds      | What were the refund numbers last week?
            much     | tickets_sold | How much did we sell in tickets last week?
            gross    | takings      | What were our gross takings last week?
            everything | box_office | How much did we make on tickets and everything last week?
            lines    | orders       | How many order lines did we have last week?
            line     | orders       | What was the number of orders with a line last week?
            people   | orders       | How many people placed orders last week?
            customers | orders      | How many customers placed orders last week?
            can      | takings      | What can we take this week?
            could    | takings      | What could we take this week?
            would    | takings      | What would we take this week?
            """)
    void aSmallWordThatCanChangeTheAnswerIsAskedAbout(String word, String pick, String question) {
        pick("\"" + pick + "\"");
        Outcome.Ask ask = (Outcome.Ask) reader.read(question, ALL, run());
        assertThat(((Option.Agreed) ask.options().getFirst()).ignoring()).as("shown before the click").contains(word);
    }

    /** What a person clicks away is in the reading, so the answer can say so; and only what was really open. */
    @Test
    void aChoiceGoesOnWithoutTheModel() {
        String students = "How many student tickets did we sell in March?";
        Outcome read = reader.choose(students, new Option.Agreed("tickets_sold", List.of("student", "other")), ALL);
        assertThat(told(read)).isEqualTo("tickets_sold 1 Mar - 31 Mar");
        assertThat(((Outcome.Read) read).reading().ignored()).containsExactly("student");

        assertThat(told(reader.choose(students, new Option.Agreed("tickets_sold", List.of()), ALL)))
                .isEqualTo("ASK tickets_sold without student");
        assertThat(told(reader.choose("What was our revenue last weekend?",
                new Option.Agreed("box_office", List.of("revenue")), ALL)))
                .as("nobody has to find a telltale word for a figure that a person chose")
                .isEqualTo("box_office 11 Apr - 12 Apr");
        assertThat(model.received()).isEmpty();
    }

    @Test
    void datesThatComeLaterAreReadLikeTheRest() {
        Option.Agreed takings = new Option.Agreed("takings", List.of());
        assertThat(told(reader.choose("How much did we take?", takings, "last week", ALL)))
                .isEqualTo("takings 6 Apr - 12 Apr");
        assertThat(told(reader.choose("How much did we take?", takings, "last week, online", ALL)))
                .isEqualTo("ASK takings without online");
        assertThat(told(reader.choose("How much did we take?", takings, "last year", ALL)))
                .isEqualTo("ASK takings without last,year");
        assertThat(told(reader.choose("How much did we take?", takings, "", ALL))).isEqualTo("ASK FOR DATES takings");
        assertThat(told(reader.choose("How much did we take?", takings, "last week at Millfold", COAST)))
                .isEqualTo("DECLINE");
        assertThat(told(reader.choose("How much did we take in March?", takings, "last week", ALL)))
                .as("two periods").isEqualTo("ASK");
    }

    /** £0.00 for Millfold would be a wrong number that looks right. */
    @Test
    void aPlaceOutOfSightIsDeclinedByNameBeforeTheModelIsAsked() {
        for (String place : List.of("Millfold", "Inland")) {
            Outcome.Decline declined = new Outcome.Decline("You can't see " + place + ".");
            assertThat(reader.read("What did " + place + " take online last week?", COAST, run())).isEqualTo(declined);
            assertThat(reader.choose("What did " + place + " take last week?",
                    new Option.Agreed("takings", List.of()), COAST)).isEqualTo(declined);
        }
        assertThat(model.received()).isEmpty();

        assertThat(place("Takings last week", COAST).named()).isEmpty();
        assertThat(place("Takings last week", COAST).cinemas()).as("the heading names these")
                .isEqualTo(CINEMAS.subList(0, 4));
        assertThat(place("Takings at the Coast sites last week", ALL).cinemas()).isEqualTo(CINEMAS.subList(0, 4));
        assertThat(place("Takings at Tidewell last week", COAST).cinemas()).containsExactly(CINEMAS.get(2));
    }

    @Test
    void everyQuestionBackButTheOneForDatesOffersAQuery() {
        for (String question : List.of("Online takings last week", "Takings at Tidewell and Millfold last week",
                "Takings by film last week")) {
            assertThat(((Outcome.Ask) reader.read(question, ALL, run())).options()).last()
                    .isEqualTo(new Option.WriteQuery());
        }
        assertThat(((Outcome.Ask) reader.read("Our takings?", ALL, run())).options())
                .containsExactly(new Option.Agreed("takings", List.of()));
    }

    private Place place(String question, Sight sight) {
        return ((Outcome.Read) reader.read(question, sight, run())).reading().place();
    }

    private void pick(String names) {
        model.enqueueReply("{\"figures\": [" + names + "]}");
    }

    private static Run run() {
        return new Run("test", 1, 1);
    }

    /** An outcome in one line. */
    private static String told(Outcome outcome) {
        return switch (outcome) {
            case Outcome.Read(Reading r) -> r.figure().name() + " " + told(r.period())
                    + r.place().named().map(name -> " at " + name).orElse("")
                    + r.film().map(film -> " for " + film).orElse("")
                    + (r.split() == Split.NONE ? "" : " by " + r.split());
            case Outcome.Ask ask -> ((ask.needsDates() ? "ASK FOR DATES " : "ASK ") + ask.options().stream()
                    .filter(Option.Agreed.class::isInstance).map(option -> told((Option.Agreed) option))
                    .collect(Collectors.joining(" or "))).strip();
            case Outcome.OneOff() -> "WRITE A QUERY";
            case Outcome.Decline decline -> "DECLINE";
        };
    }

    private static String told(Option.Agreed option) {
        return option.figure() + (option.ignoring().isEmpty() ? "" : " without " + String.join(",", option.ignoring()));
    }

    private static String told(Period period) {
        return told(period.from()) + (period.from().equals(period.to()) ? "" : " - " + told(period.to()));
    }

    private static String told(LocalDate date) {
        return DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(date);
    }
}
