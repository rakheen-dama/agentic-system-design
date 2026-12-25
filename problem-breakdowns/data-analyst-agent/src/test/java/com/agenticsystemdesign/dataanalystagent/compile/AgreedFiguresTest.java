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
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** From an agreed sentence to its number: code reads the names and dates, and writes the SQL. */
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
        assertThat(ask("What did we take last weekend, all cinemas together?"))
                .containsExactly(Map.entry("all", new BigDecimal("23771.80")));
        assertThat(ask("How much did Ferry Road take on Saturday?"))
                .containsExactly(Map.entry("all", new BigDecimal("2021.70")));

        Map<String, String> questions = Map.of(
                "takings", "What did we take in March?",
                "box_office", "What was the box office in March?",
                "snack_sales", "What were our snack sales in March?",
                "booking_fees", "What were our booking fees in March?",
                "refunds", "How much did we give back in refunds in March?",
                "tickets_sold", "How many tickets did we sell in March?",
                "orders", "How many orders did we have in March?",
                "average_ticket_price", "What did a ticket cost on average in March?",
                "snacks_per_ticket", "Snacks per ticket in March",
                "takings_per_open_day", "Takings per open day in March");
        for (Map.Entry<String, String> question : questions.entrySet()) {
            assertThat(ask(question.getValue())).as(question.getValue())
                    .containsExactlyEntriesOf(byHand(question.getKey(), Split.NONE));
        }
        assertThat(model.received()).as("each is a sentence that the figure's owner agreed to").isEmpty();
    }

    /** Lantern Quay was closed for three weeks of March, so its average counts for less than the others'. */
    @Test
    void theTotalOfAnAverageIsTheAverageOfEverything() throws Exception {
        Map<String, BigDecimal> lines = ask("Takings per open day by cinema in March");
        BigDecimal total = lines.remove("all");

        assertThat(lines).containsExactlyInAnyOrderEntriesOf(byHand("takings_per_open_day", Split.CINEMA));
        assertThat(total).isEqualTo(byHand("takings_per_open_day", Split.NONE).get("all"));
        assertThat(lines.values().stream().mapToDouble(BigDecimal::doubleValue).average().orElseThrow())
                .as("an average of averages").isNotCloseTo(total.doubleValue(), within(1.0));
    }

    private Map<String, BigDecimal> ask(String question) throws SQLException {
        Outcome outcome = reader.read(UUID.randomUUID(), question,
                people.sight(people.find("Edda").orElseThrow()), runs.start());
        assertThat(outcome).as(question).isInstanceOf(Outcome.Agreed.class);
        try (Connection connection = logins.open(Login.ALL)) {
            return ByHand.figures(JdbcClient.create(new SingleConnectionDataSource(connection, true)),
                    compiler.compile(((Outcome.Agreed) outcome).reading()).sql());
        }
    }

    private static Map<String, BigDecimal> byHand(String figure, Split split) {
        return ByHand.figures(superuser(), ByHand.sql(figure, null, null, split, MARCH));
    }
}
