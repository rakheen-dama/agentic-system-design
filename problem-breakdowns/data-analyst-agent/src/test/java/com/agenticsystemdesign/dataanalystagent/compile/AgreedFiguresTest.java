package com.agenticsystemdesign.dataanalystagent.compile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.read.Outcome;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.read.QuestionReader;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import com.agenticsystemdesign.dataanalystagent.support.ByHand;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** From a question to its number: the model names the figure, code reads the rest and writes the SQL. */
class AgreedFiguresTest extends WithDatabase {

    private static final Period MARCH = new Period(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31));

    @Autowired private QuestionReader reader;
    @Autowired private Compiler compiler;
    @Autowired private People people;
    @Autowired private Runs runs;

    @BeforeEach
    void addUpTheTillsByHand() {
        ByHand.setUp(superuser());
    }

    @AfterEach
    void cleanUp() {
        ByHand.remove(superuser());
    }

    /** An order with two tickets and two snacks makes four rows in a join. Here each table is added up on its own. */
    @Test
    void everyAgreedFigureEqualsWhatTheTillsAddUpTo() throws Exception {
        assertThat(ask("What did we take last weekend, all cinemas together?", "takings"))
                .containsExactly(Map.entry("all", new BigDecimal("23771.80")));
        assertThat(ask("How much did Ferry Road take on Saturday?", "takings"))
                .containsExactly(Map.entry("all", new BigDecimal("2021.70")));

        Map<String, String> questions = Map.of(
                "takings", "What did we take in March?",
                "box_office", "How much money did we make on tickets in March?",
                "snack_sales", "What did people spend on food and drink in March?",
                "booking_fees", "How much did we earn in booking charges in March?",
                "refunds", "How much did we pay back to customers in March?",
                "tickets_sold", "How many tickets did we sell in March?",
                "orders", "How many transactions did we have in March?",
                "average_ticket_price", "What did a ticket cost on average in March?",
                "snacks_per_ticket", "How much was spent on snacks per head in March?",
                "takings_per_open_day", "What do we take on a normal day in March?");
        for (Map.Entry<String, String> question : questions.entrySet()) {
            assertThat(ask(question.getValue(), question.getKey())).as(question.getValue())
                    .containsExactlyEntriesOf(byHand(question.getKey(), Split.NONE));
        }
    }

    /** Lantern Quay was closed for three weeks of March, so its average counts for less than the others'. */
    @Test
    void theTotalOfAnAverageIsTheAverageOfEverything() throws Exception {
        Map<String, BigDecimal> lines = ask("What does each cinema take on a normal day in March?",
                "takings_per_open_day");
        BigDecimal total = lines.remove("all");

        assertThat(lines).containsExactlyInAnyOrderEntriesOf(byHand("takings_per_open_day", Split.CINEMA));
        assertThat(total).isEqualTo(byHand("takings_per_open_day", Split.NONE).get("all"));
        assertThat(lines.values().stream().mapToDouble(BigDecimal::doubleValue).average().orElseThrow())
                .as("an average of averages").isNotCloseTo(total.doubleValue(), within(1.0));
    }

    private Map<String, BigDecimal> ask(String question, String figure) throws SQLException {
        model.enqueueReply("{\"figures\": [\"" + figure + "\"]}");
        Outcome outcome = reader.read(question, people.sight(people.find("Edda").orElseThrow()), runs.start());
        assertThat(outcome).as(question).isInstanceOf(Outcome.Read.class);
        try (Connection connection = logins.open(Login.ALL)) {
            return ByHand.figures(JdbcClient.create(new SingleConnectionDataSource(connection, true)),
                    compiler.compile(((Outcome.Read) outcome).reading()).sql());
        }
    }

    private static Map<String, BigDecimal> byHand(String figure, Split split) {
        return ByHand.figures(superuser(), ByHand.sql(figure, null, null, split, MARCH));
    }
}
