package com.agenticsystemdesign.dataanalystagent.oneoff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.Answered;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.GaveUp;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** A question that no agreed figure covers: the model writes the query, and code looks at its plan before it runs. */
class OneOffSqlTest extends WithDatabase {

    private static final String QUESTION = "What were our takings from online orders last weekend?";
    private static final String ONLINE = "channel = 'ONLINE' AND o.business_day BETWEEN '2026-04-11' AND '2026-04-12'";
    private static final String JOINED =
            "SELECT sum(o.takings) FROM order_facts o JOIN ticket_facts t USING (order_id) WHERE o." + ONLINE;
    private static final String DISTINCT = JOINED.replace("sum(", "sum(DISTINCT ");
    private static final String ALONE = "SELECT sum(o.takings) FROM order_facts o WHERE "
            + "o.order_id IN (SELECT order_id FROM ticket_facts) AND o." + ONLINE;

    @Autowired private OneOffSql oneOffSql;
    @Autowired private Runs runs;
    @MockitoSpyBean private Gate gate; // the real one: it only counts

    @Test
    void aSumThatAJoinMultipliesIsRefusedBeforeItRuns() {
        model.enqueueReply(JOINED).enqueueReply("```sql\n" + ALONE + ";\n```");
        Answered answered = (Answered) ask(QUESTION);
        assertThat(answered.ran().table().rows()).hasToString("[[8373.50]]");
        assertThat(answered.ran().query().sql()).isEqualTo(ALONE);
        verify(gate, times(1)).run(any(), any());
        assertThat(model.received().getLast().messages().getLast().content())
                .startsWith("The sum would be too high: it adds up a column of order_facts after a join with ticket_facts")
                .endsWith("\nWrite the whole statement again, corrected.");
    }

    @Test
    void afterThreeRefusalsThereIsNoFigure() {
        model.enqueueReply(JOINED).enqueueReply(DISTINCT).enqueueReply("SELECT takings FROM nowhere");
        assertThat(ask(QUESTION)).isEqualTo(
                new GaveUp(3, "PostgreSQL refused it: relation \"nowhere\" does not exist"));
        verify(gate, never()).run(any(), any());
    }

    /** The check sees joins, and nothing else: every snack sold that weekend, not only those of families. */
    @Test
    void aWrongQueryWithoutAJoinPasses() {
        model.enqueueReply("SELECT sum(amount) FROM snack_facts WHERE business_day BETWEEN '2026-04-11' AND '2026-04-12'");
        Answered answered = (Answered) ask("Snack money from families last weekend, so orders with a child ticket?");
        assertThat(answered.ran().table().rows()).hasToString("[[6654.60]]");
    }

    private OneOffAnswer ask(String question) {
        return oneOffSql.answer(question, Login.ALL, runs.start());
    }
}
