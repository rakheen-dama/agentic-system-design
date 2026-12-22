package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.agenticsystemdesign.humanintheloop.support.CrashingExecutor.Accident;
import com.agenticsystemdesign.humanintheloop.support.InMemoryDeskTest;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.JsonNode;

/** Step 4: what a yes is worth when the world doesn't hold still. */
class ExecutorTest extends InMemoryDeskTest {

    @Test
    void anActionRunsOnceAndOnlyOnTheFactsItWasJudgedOn() {
        // The refund is paid and the answer gets lost. The step runs again, and finds the refund.
        executor.order(Accident.ANSWER_LOST);
        String run = twoSeats();
        decide("ben", card(run, "Refund £64.00", 1), approve());
        finished(run);
        assertThat(ran(run)).containsExactly("1 ben refunded £64.00 on BW-3107");
        assertThat(refunded()).isEqualTo(64_00);
        assertThat(told()).isEqualTo("DONE: refunded £64.00 on BW-3107.");
        resetOrder();

        // While the card is open, somebody refunds £32 at the till. Ben's yes was to another order than this one.
        run = twoSeats();
        JsonNode read = card(run, "Refund £64.00", 1);
        jdbc.sql("update orders set refunded_pence = 3200, row_version = row_version + 1 where id = 'BW-3107'").update();
        assertThat(decide("ben", read, approve()).status()).isEqualTo(200);
        JsonNode again = card(run, "Refund £64.00", 2);
        assertThat(again.path("text").asString()).contains("refunded so far £32.00. Afterwards: £96.00 refunded",
                "the order has changed");
        assertThat(refunded()).isEqualTo(32_00);
        assertThat(ran(run)).isEmpty();

        // The database holds the same line: no execution without a decision to run exactly that version.
        String id = again.path("proposalId").asString();
        assertThatThrownBy(() -> insertExecution(id, 2)).as("undecided")
                .isInstanceOf(DataIntegrityViolationException.class);
        decide("ben", again, reject("They had their money at the till."));
        finished(run);
        assertThatThrownBy(() -> insertExecution(id, 2)).as("rejected")
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(refunded()).isEqualTo(32_00);
    }

    private String twoSeats() {
        model().enqueueToolCall("refund_order", WHOLE.replace("192", "64")).enqueueReply("Goodbye");
        return write(CLAIM, "by-risk");
    }

    private void insertExecution(String proposalId, int version) {
        jdbc.sql("insert into executions (proposal_id, version, result) values (:id, :version, 'paid')")
                .param("id", proposalId).param("version", version).update();
    }
}
