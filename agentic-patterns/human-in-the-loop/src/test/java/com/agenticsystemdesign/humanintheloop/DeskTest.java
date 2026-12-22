package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.agenticsystemdesign.humanintheloop.support.InMemoryDeskTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Step 2: the same message under three policies. */
class DeskTest extends InMemoryDeskTest {

    @Test
    void theSameMessageMakesNoCardTwoCardsOrTheOneThatMatters() {
        script();
        String unasked = write(CLAIM, "act-all");
        finished(unasked);
        assertThat(ran(unasked)).containsExactly("1 the policy the note is on the order",
                "1 the policy refunded £192.00 on BW-3107");
        assertThat(refunded()).isEqualTo(192_00);
        reset();

        script();
        String flooded = write(CLAIM, "ask-all");
        JsonNode note = card(flooded, "Put a note", 1);
        assertThat(ran(flooded)).isEmpty();
        assertThat(decide("ana", note, approve()).status()).isEqualTo(200);
        JsonNode refund = card(flooded, "Refund", 1);
        // Ana clicks the note's card again. The refund's card is open now, and is a version 1 too.
        Answer secondClick = decide("ana", note, approve());
        assertThat(secondClick.status()).isEqualTo(409);
        assertThat(secondClick.detail()).isEqualTo("already decided by ana");
        assertThat(refunded()).isZero();
        assertThat(decide("ana", refund, approve()).status()).isEqualTo(200);
        finished(flooded);
        assertThat(refunded()).isEqualTo(192_00);
        reset();

        script();
        String byRisk = write(CLAIM, "by-risk");
        JsonNode only = card(byRisk, "Refund", 1);
        assertThat(run(byRisk).path("status").asString()).isEqualTo("WAITING");
        assertThat(ran(byRisk)).containsExactly("1 the policy the note is on the order");
        assertThat(refunded()).isZero();
        assertThat(cards(byRisk)).hasSize(1);
        assertThat(only.path("asks").asString()).isEqualTo("MANAGER");
        assertThat(only.path("text").asString()).contains("Refund £192.00 to Imogen Hale, order BW-3107",
                "Paid £192.00 for 6 seats, refunded so far £0.00. Afterwards: £192.00 refunded, £0.00 left.",
                "Can't be undone. 1 customer.", "Asks a MANAGER because: more than £150 refunded on this order.",
                "The agent says (not checked): \"The manager promised it\"", "The customer wrote: \"" + CLAIM + "\"", "You can change: amount.", "No answer by");
        decide("ana", only, approve());
        assertThat(finished(byRisk).path("reply").asString()).isEqualTo("Goodbye");
    }

    private void script() {
        model().enqueueToolCall("add_note", NOTE).enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
    }

    private void reset() {
        resetOrder();
    }
}
