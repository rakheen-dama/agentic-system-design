package com.agenticsystemdesign.dataanalystagent.naive;

import static com.agenticsystemdesign.dataanalystagent.support.WrittenByTheModel.ORDERS_TIMES_TICKETS;
import static com.agenticsystemdesign.dataanalystagent.support.WrittenByTheModel.TICKETS_TIMES_SNACKS;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql.Reply;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql.Reply.Said;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The comparison has to be a fair one: errors are mended, a no is a no, and every number that comes back is shown. */
class UncheckedSqlTest extends WithDatabase {

    @Autowired private UncheckedSql uncheckedSql;
    @Autowired private Runs runs;

    @Test
    void sqlThatRunsIsTheAnswerRightOrWrong() {
        model.enqueueReply(TICKETS_TIMES_SNACKS).enqueueReply(ORDERS_TIMES_TICKETS);
        Reply raw = uncheckedSql.overRawTables("What did we take last weekend, all cinemas together?", runs.start());
        Reply clean = uncheckedSql.overCleanTables("How much did Ferry Road take on Saturday?", runs.start());

        assertThat(raw.table().rows()).hasToString("[[43004.00]]");
        assertThat(clean.table().rows()).hasToString("[[6325.60]]");
        assertThat(model.received().getFirst().messages().getLast().content())
                .contains("CREATE TABLE refunds", "A refund counts on the day").doesNotContain("order_facts");
        assertThat(model.received().getLast().messages().getLast().content())
                .contains("CREATE TABLE order_facts").doesNotContain("CREATE TABLE refunds");
    }

    @Test
    void errorsGoBackToTheModelAndANoIsNotAnError() {
        model.enqueueReply("SELECT nothing").enqueueReply("SELECT 42 AS answer");
        assertThat(uncheckedSql.overCleanTables("Why?", runs.start())).extracting(Reply::said).isEqualTo(Said.ROWS);
        assertThat(model.received().getLast().messages().getLast().content()).isEqualTo(
                "PostgreSQL refused it: column \"nothing\" does not exist\nWrite the whole statement again, corrected.");

        model.enqueueReply("NO: no idea").enqueueReply("ASK: what?");
        assertThat(uncheckedSql.overCleanTables("Why?", runs.start()).said()).isEqualTo(Said.NO);
        assertThat(uncheckedSql.overRawTables("Why?", runs.start()).said()).isEqualTo(Said.ASKS);

        model.enqueueReply("SELECT a").enqueueReply("SELECT b").enqueueReply("SELECT c");
        assertThat(uncheckedSql.overRawTables("Why?", runs.start()))
                .isEqualTo(new Reply(Said.FAILED, null, null, "column \"c\" does not exist"));
    }
}
