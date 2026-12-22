package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.humanintheloop.support.CrashingExecutor.Accident;
import com.agenticsystemdesign.humanintheloop.support.DevServerDeskTest;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;

/**
 * The worker dies between the yes and the money: before the refund, or after it and before anybody knows. On a real
 * server, because the in-memory one never gives a dead worker's work to the next.
 */
class WorkerRestartTest extends DevServerDeskTest {

    @ParameterizedTest
    @EnumSource(names = {"DIES_BEFORE", "DIES_AFTER"})
    void aYesOutlivesTheWorkerAndTheMoneyMovesOnce(Accident accident) throws Exception {
        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        JsonNode card = card(run, "Refund £192.00", 1);
        executor.order(accident);
        assertThat(decide("ben", card, editAmount("64", "Two seats")).status()).isEqualTo(200);
        assertThat(executor.hanging().await(30, TimeUnit.SECONDS)).isTrue();
        workers.kill();
        assertThat(refunded()).isEqualTo(accident == Accident.DIES_BEFORE ? 0 : 64_00);

        workers.start();

        finished(run);
        assertThat(ran(run)).containsExactly("2 ben refunded £64.00 on BW-3107");
        assertThat(refunded()).isEqualTo(64_00);
    }

    @Test
    void anOpenCardOutlivesTheWorker() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        JsonNode card = card(run, "Refund £192.00", 1);
        workers.kill();
        workers.start();
        assertThat(cards(run)).containsExactly(card);
        assertThat(decide("ben", card, editAmount("64", "Two seats")).status()).isEqualTo(200);
        finished(run);
        assertThat(refunded()).isEqualTo(64_00);
    }
}
