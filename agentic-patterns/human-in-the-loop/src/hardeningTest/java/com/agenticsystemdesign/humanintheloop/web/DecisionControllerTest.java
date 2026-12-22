package com.agenticsystemdesign.humanintheloop.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import com.agenticsystemdesign.humanintheloop.box.Assessor;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords;
import com.agenticsystemdesign.humanintheloop.box.Theatre;
import com.agenticsystemdesign.humanintheloop.card.Decision.Kind;
import com.agenticsystemdesign.humanintheloop.policy.Mode;
import com.agenticsystemdesign.humanintheloop.support.DevServerDeskTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class DecisionControllerTest extends DevServerDeskTest {

    @Autowired private People people;
    @Autowired private DeskRecords records;
    @Autowired private Assessor assessor;
    @Autowired private Theatre theatre;
    @Autowired private DeskController desk;

    /** A start whose answer was lost may have started the run: only a run that Temporal doesn't know is STOPPED. */
    @Test
    void aFailedStartStopsOnlyARunThatNeverStarted() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        String started = write(CLAIM, "by-risk");
        JsonNode card = card(started, "Refund £192.00", 1);
        records.start("never-" + System.nanoTime(), "BW-3107", CLAIM, Mode.BY_RISK);
        String never = jdbc.sql("select id from runs where id like 'never-%' order by created_at desc limit 1")
                .query(String.class).single();

        desk.startFailed(started);
        desk.startFailed(never);

        assertThat(run(started).path("status").asString()).isEqualTo("WAITING");
        assertThat(run(never).path("status").asString()).isEqualTo("STOPPED");
        decide("ana", card, reject("No."));
        finished(started);
    }

    /**
     * Ben has sent his change. Before it is judged, Ana says yes and the money is gone. On that order £64 can't be
     * refunded any more, but that isn't why Ben's change doesn't count.
     */
    @Test
    void whoeverIsTooLateIsToldWhoDecidedAndNotThatTheirChangeIsForbidden() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        String run = write(CLAIM, "by-risk");
        String id = card(run, "Refund £192.00", 1).path("proposalId").asString();
        Assessor slow = spy(assessor);
        doAnswer(edit -> {
            decide("ana", id, 1, approve());
            finished(run);
            return edit.callRealMethod();
        }).when(slow).edit(any(), any(), any(), any());
        DecisionController controller = new DecisionController(people, records, slow, theatre, temporal);

        assertThatThrownBy(() -> controller.decide("Bearer ben-token", id,
                new DecisionController.Body(1, Kind.EDIT, Map.of("amount", "64"), "Two seats")))
                .hasMessageContaining("409").hasMessageContaining("already decided by ana");
        assertThat(refunded()).isEqualTo(192_00);
    }
}
