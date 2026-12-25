package com.agenticsystemdesign.dataanalystagent.naive;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql.Reply;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The comparison has to be a fair one: errors are mended, a no is a no, and every number that comes back is shown. */
class UncheckedSqlTest extends WithDatabase {

    /** Written by qwen3.5:4b for this question. */
    private static final String TICKETS_TIMES_SNACKS = """
            SELECT COALESCE(SUM(t.price) + COALESCE(SUM(s.amount), 0) + COALESCE(SUM(o.booking_fee), 0) \
            - COALESCE(SUM(r.amount), 0), 0) AS takings
            FROM orders o JOIN tickets t ON o.id = t.order_id LEFT JOIN snacks s ON o.id = s.order_id
            LEFT JOIN refunds r ON o.id = r.order_id
            WHERE (o.paid_at - INTERVAL '6 hours')::date BETWEEN '2026-04-11' AND '2026-04-12'""";
    private static final String ORDERS_TIMES_TICKETS = """
            SELECT COALESCE(SUM(af.takings), 0) AS total_takings
            FROM order_facts af
            JOIN ticket_facts tf ON af.order_id = tf.order_id
            WHERE af.cinema = 'Ferry Road'
              AND tf.business_day = '2026-04-11'""";

    @Autowired private UncheckedSql uncheckedSql;
    @Autowired private Runs runs;

    @Test
    void sqlThatRunsIsTheAnswerRightOrWrong() {
        model.enqueueReply(TICKETS_TIMES_SNACKS).enqueueReply(ORDERS_TIMES_TICKETS);
        Reply raw = uncheckedSql.overRawTables("What did we take last weekend, all cinemas together?", runs.start());
        Reply clean = uncheckedSql.overCleanTables("How much did Ferry Road take on Saturday?", runs.start());

        assertThat(((Reply.Rows) raw).table().rows()).hasToString("[[43004.00]]");
        assertThat(((Reply.Rows) clean).table().rows()).hasToString("[[6325.60]]");
        assertThat(model.received().getFirst().messages().getLast().content())
                .contains("CREATE TABLE refunds", "A refund counts on the day").doesNotContain("order_facts");
        assertThat(model.received().getLast().messages().getLast().content())
                .contains("CREATE TABLE order_facts").doesNotContain("CREATE TABLE refunds");
    }

    @Test
    void errorsGoBackToTheModelAndANoIsNotAnError() {
        model.enqueueReply("SELECT nothing").enqueueReply("SELECT 42 AS answer");
        assertThat(uncheckedSql.overCleanTables("Why?", runs.start())).isInstanceOf(Reply.Rows.class);
        assertThat(model.received().getLast().messages().getLast().content()).isEqualTo(
                "PostgreSQL refused it: column \"nothing\" does not exist\nWrite the whole statement again, corrected.");

        model.enqueueReply("NO: no idea").enqueueReply("ASK: what?");
        assertThat(uncheckedSql.overCleanTables("Why?", runs.start())).isEqualTo(new Reply.No());
        assertThat(uncheckedSql.overRawTables("Why?", runs.start())).isEqualTo(new Reply.Asks());

        model.enqueueReply("SELECT a").enqueueReply("SELECT b").enqueueReply("SELECT c");
        assertThat(uncheckedSql.overRawTables("Why?", runs.start()))
                .isEqualTo(new Reply.Failed("column \"c\" does not exist"));
    }
}
