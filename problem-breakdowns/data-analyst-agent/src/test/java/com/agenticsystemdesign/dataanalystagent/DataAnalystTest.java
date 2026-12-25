package com.agenticsystemdesign.dataanalystagent;

import static com.agenticsystemdesign.dataanalystagent.support.WrittenByTheModel.ORDERS_TIMES_TICKETS;
import static com.agenticsystemdesign.dataanalystagent.support.WrittenByTheModel.TICKETS_TIMES_SNACKS;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.answer.SavedResults;
import com.agenticsystemdesign.dataanalystagent.desk.Desk;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.desk.Reply;
import com.agenticsystemdesign.dataanalystagent.desk.Reply.Status;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The lesson, step by step, from a question to what a person reads. The model is scripted with what qwen3.5:4b writes.
 * Three steps have a test of their own beside this one: {@code AgreedFiguresTest} (each figure against the tills),
 * {@code OneOffSqlTest} (the check before the run) and {@code GateTest} (logins, statements and the clock).
 */
class DataAnalystTest extends WithDatabase {

    private static final String WEEKEND = "What did we take last weekend, all cinemas together?";
    private static final String ONLINE = "What were our takings from online orders last weekend?";

    @Autowired private Desk desk;
    @Autowired private People people;
    @Autowired private UncheckedSql uncheckedSql;
    @Autowired private SavedResults results;
    @Autowired private Runs runs;

    @Test
    void sqlThatRunsCanStillCountEveryTicketTwice() {
        model.enqueueReply(TICKETS_TIMES_SNACKS).enqueueReply(ORDERS_TIMES_TICKETS);
        assertThat(only(uncheckedSql.overRawTables(WEEKEND, runs.start()))).isEqualTo("43004.00");
        assertThat(only(uncheckedSql.overCleanTables("How much did Ferry Road take on Saturday?", runs.start())))
                .isEqualTo("6325.60");

        String ofTheWeekend = " JOIN till.orders o ON o.id = order_id "
                + "WHERE (o.paid_at - interval '6 hours')::date IN ('2026-04-11', '2026-04-12')";
        BigDecimal oneTableAtATime = sum("SELECT sum(price) FROM till.tickets" + ofTheWeekend)
                .add(sum("SELECT sum(amount) FROM till.snacks" + ofTheWeekend))
                .add(sum("SELECT sum(o.booking_fee) FROM (SELECT id AS order_id FROM till.orders) x" + ofTheWeekend))
                .subtract(sum("SELECT sum(amount) FROM till.refunds" + ofTheWeekend));
        assertThat(oneTableAtATime).isEqualTo("23771.80");

        Reply weekend = ask("Edda", WEEKEND, "takings");
        assertThat(number(weekend)).isEqualTo("23771.80");
        assertThat(weekend.text())
                .startsWith("OFFICIAL   Takings, all 8 cinemas, 11 to 12 April 2026\n").contains("\n             £23,771.80\n");
        assertThat(number(ask("Edda", "How much did Ferry Road take on Saturday?", "takings"))).isEqualTo("2021.70");
    }

    @Test
    void onlyTheCompilerWritesAnOfficialFigure() {
        Reply agreed = ask("Edda", WEEKEND, "takings");
        SavedResults.Stored official = results.find(agreed.result().orElseThrow().id()).orElseThrow();
        assertThat(official.official()).isTrue();
        assertThat(official.figure()).isEqualTo("takings");
        assertThat(official.version()).isEqualTo(1);
        assertThat(official.sql()).contains("UNION ALL");
        assertThat(official.rows()).hasToString("[[23771.80]]");

        // The same number, from a query that a model wrote.
        Reply asked = desk.ask(people.find("Edda").orElseThrow(), ONLINE);
        model.enqueueReply("SELECT 23771.80 AS official_takings");
        Reply written = desk.choose(asked.question(), asked.options().getLast());
        SavedResults.Stored oneOff = results.find(written.result().orElseThrow().id()).orElseThrow();
        assertThat(oneOff.official()).isFalse();
        assertThat(oneOff.figure()).isNull();
        assertThat(oneOff.rows()).isEqualTo(official.rows());
        assertThat(written.text()).startsWith("NOT AN AGREED FIGURE, for all 8 cinemas\n")
                .endsWith("Written for this question by a model. Check it before you use it.\n");
    }

    @Test
    void aQuestionWithAnUnexplainedWordIsAsked() {
        Reply students = ask("Edda", "How many student tickets did we sell in March?", "tickets_sold");
        assertThat(students.status()).isEqualTo(Status.ASKED);
        assertThat(students.result()).isEmpty();
        assertThat(students.text()).isEqualTo("""
                No agreed figure covers 'student'.
                  1. Tickets sold, without regard to 'student'
                  2. A query written for this question. It won't be an agreed figure""");

        Reply all = desk.choose(students.question(), students.options().getFirst());
        assertThat(number(all)).isEqualTo("20019");
        assertThat(all.text()).startsWith(
                "OFFICIAL   Tickets sold, without regard to 'student', all 8 cinemas, 1 to 31 March 2026\n");

        // No list of ours has this word. That is why it asks.
        Reply matinees = ask("Edda", "How were the matinees at Old Granary last month, ticket numbers wise?",
                "tickets_sold");
        assertThat(matinees.status()).isEqualTo(Status.ASKED);
        assertThat(matinees.text()).startsWith("No agreed figure covers 'matinees', 'wise'.");

        assertThat(ask("Edda", "What was our revenue last weekend?", "takings").text()).isEqualTo("""
                No agreed figure covers 'revenue'.
                  1. Takings, without regard to 'revenue'
                  2. Box office, without regard to 'revenue'
                  3. A query written for this question. It won't be an agreed figure""");

        Reply when = ask("Edda", "How much did we take?", "takings");
        assertThat(when.needsDates()).isTrue();
        assertThat(when.text()).isEqualTo("For which dates?\n  1. Takings");
        assertThat(desk.choose(when.question(), "last week").text())
                .startsWith("OFFICIAL   Takings, all 8 cinemas, 6 to 12 April 2026\n");

        Reply lanternQuay = ask("Edda", "What did Lantern Quay take in March?", "takings");
        assertThat(number(lanternQuay)).isEqualTo("7612.40");
        assertThat(lanternQuay.text()).startsWith("OFFICIAL   Takings, Lantern Quay, 1 to 31 March 2026\n")
                .contains("Lantern Quay was closed from 9 to 29 March 2026: flood repairs.\n");
        assertThat(ask("Edda", "What did we take in December?", "takings").text())
                .isEqualTo("The data covers 2 January 2026 to 13 April 2026.");
    }

    @Test
    void theAnswerHoldsOnlyWhatTheResultSays() {
        model.respondWith(request -> {
            throw new AssertionError("no model is asked to write an answer");
        });
        assertThat(ask("Edda", "Takings at Ferry Road by day last week", null).text()).isEqualTo("""
                OFFICIAL   Takings by day, Ferry Road, 6 to 12 April 2026
                             Monday 6 April                                                               £1,154.20
                             Tuesday 7 April                                                              £1,027.20
                             Wednesday 8 April                                                              £877.50
                             Thursday 9 April                                                             £1,118.20
                             Friday 10 April                                                              £1,994.50
                             Saturday 11 April                                                            £2,021.70
                             Sunday 12 April                                                              £1,665.40
                             All together                                                                 £9,858.70
                           Highest: Saturday 11 April, £2,021.70. Lowest: Wednesday 8 April, £877.50.
                Means      all the money that came in: tickets, snacks and booking fees, less refunds (takings v1,
                           Finance)
                Data       up to Monday 13 April 2026.
                """);

        // Two days of a week can't be its worst week.
        String weeks = ask("Edda", "How many tickets did we sell each week in March?", "tickets_sold").text();
        assertThat(weeks.lines().toList().get(1)).contains("week of 23 February", "(1 of 7 days)").endsWith(" 902");
        assertThat(weeks).containsPattern("week of 9 March +\\(Lantern Quay closed for 7 of 7 days\\) +4,477\n")
                .containsPattern("week of 30 March +\\(2 of 7 days\\) +952\n")
                .contains("Not ranked: 5 of the 6 lines don't cover a full week.").doesNotContain("Highest", "Lowest");
        assertThat(ask("Edda", "Takings by month this year", null).text())
                .contains("(13 of 30 days)", "Not ranked: 3 of the 4 lines don't cover a full month.")
                .doesNotContain("Lowest");

        assertThat(ask("Edda", "Takings at Lantern Quay on 15 March", null).text())
                .startsWith("OFFICIAL   Takings, Lantern Quay, Sunday 15 March 2026\n").contains("£0.00\n", "flood repairs");
    }

    @Test
    void aOneOffQueryIsRefusedMendedAndMarked() {
        String joined = "SELECT sum(o.takings) FROM order_facts o JOIN ticket_facts t USING (order_id) "
                + "WHERE o.channel = 'ONLINE' AND o.business_day BETWEEN '2026-04-11' AND '2026-04-12'";
        Reply asked = desk.ask(people.find("Edda").orElseThrow(), ONLINE);
        assertThat(asked.text()).startsWith("No agreed figure covers 'from', 'online', 'orders'.")
                .contains("1. Takings, without regard to 'from', 'online', 'orders'\n");
        assertThat(model.received()).as("\"takings\" is a figure's own name").isEmpty();

        model.enqueueReply(joined).enqueueReply(joined.replace("JOIN ticket_facts t USING (order_id) WHERE",
                "WHERE order_id IN (SELECT order_id FROM ticket_facts) AND"));
        Reply mended = desk.choose(asked.question(), asked.options().getLast());
        assertThat(number(mended)).isEqualTo("8373.50");
        assertThat(mended.text()).startsWith("NOT AN AGREED FIGURE");
        assertThat(runs.find(mended.runId()).orElseThrow().trace()).filteredOn(event -> event.kind()
                .equals("QUERY_REFUSED")).singleElement().satisfies(event ->
                        assertThat(event.data().get("problem").toString()).contains("a column of order_facts"));

        model.enqueueReply(joined).enqueueReply(joined).enqueueReply(joined);
        Reply stopped = desk.choose(desk.ask(people.find("Edda").orElseThrow(), ONLINE).question(),
                asked.options().getLast());
        assertThat(stopped.status()).isEqualTo(Status.STOPPED);
        assertThat(stopped.result()).isEmpty();
        assertThat(stopped.text()).startsWith("No answer: 3 queries, and none that holds.").doesNotContain("24862");
    }

    @Test
    void aManagerSeesTheirOwnCinemasAndIsToldWhichTheyAre() {
        Reply coast = ask("Piers", WEEKEND, "takings");
        assertThat(number(coast)).isEqualTo("12108.20");
        assertThat(coast.text()).startsWith("""
                OFFICIAL   Takings, the 4 cinemas you can see: Gull Point, Ferry Road, Tidewell, Lantern Quay, 11 to
                           12 April 2026
                             £12,108.20
                """);
        assertThat(number(ask("Nell", WEEKEND, "takings"))).isEqualTo("11663.60");

        // A query that a model wrote runs under his login too, whatever it leaves out.
        Reply asked = desk.ask(people.find("Piers").orElseThrow(), ONLINE);
        model.enqueueReply("SELECT sum(takings) FROM order_facts WHERE business_day IN ('2026-04-11', '2026-04-12')");
        Reply oneOff = desk.choose(asked.question(), asked.options().getLast());
        assertThat(number(oneOff)).isEqualTo("12108.20");
        assertThat(oneOff.text()).startsWith("NOT AN AGREED FIGURE, for the 4 cinemas you can see: Gull Point, ");

        // £0.00 for a cinema that he can't see would look like an answer, behind either door.
        model.reset();
        assertThat(ask("Piers", "What did Millfold take last weekend?", null).text()).isEqualTo("You can't see Millfold.");
        assertThat(ask("Piers", "Takings in the Inland region last weekend", null).text())
                .isEqualTo("You can't see Inland.");
        assertThat(ask("Piers", "What were the online takings at Millfold last weekend?", null).status())
                .isEqualTo(Status.DECLINED);
        assertThat(model.received()).isEmpty();
    }

    /** @param figure what the model picks, or null if it isn't asked */
    private Reply ask(String person, String question, String figure) {
        if (figure != null) {
            model.enqueueReply("{\"figures\": [\"" + figure + "\"]}");
        }
        return desk.ask(people.find(person).orElseThrow(), question);
    }

    private static String number(Reply reply) {
        return reply.result().orElseThrow().table().rows().getLast().getLast().toString();
    }

    private static String only(UncheckedSql.Reply reply) {
        return ((UncheckedSql.Reply.Rows) reply).table().rows().getFirst().getFirst().toString();
    }

    private static BigDecimal sum(String sql) {
        return superuser().sql(sql).query(BigDecimal.class).single();
    }
}
