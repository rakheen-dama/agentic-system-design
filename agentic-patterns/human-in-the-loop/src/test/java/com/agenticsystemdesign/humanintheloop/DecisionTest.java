package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.agenticsystemdesign.humanintheloop.support.InMemoryDeskTest;
import io.temporal.testing.TestWorkflowEnvironment;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Step 3: what a person's yes, change, no and silence each mean. Ben is on duty, Ana is the manager. */
class DecisionTest extends InMemoryDeskTest {

    @Autowired
    private TestWorkflowEnvironment environment;

    @Test
    void anApprovalCountsOnlyForTheVersionThatWasRead() {
        String run = claim();
        JsonNode read = card(run, "Refund £192.00", 1);

        Answer edit = decide("ben", read, editAmount("160", "Imogen rang: only her mother is coming."));
        assertThat(edit.status()).isEqualTo(200);
        assertThat(edit.body().path("next").asString()).isEqualTo("version 2 waits for a MANAGER");
        JsonNode open = card(run, "Refund £160.00", 2);
        assertThat(open.path("text").asString()).contains("Changed by ben.", "only her mother is coming");

        Answer late = decide("ana", read, approve()); // Ana says yes to the £192 she read
        assertThat(late.status()).isEqualTo(409);
        assertThat(late.detail()).isEqualTo("the card is at version 2 now");
        assertThat(refunded()).isZero();

        assertThat(decide("ana", open, approve()).status()).isEqualTo(200);
        finished(run);
        assertThat(ran(run)).containsExactly("2 ana refunded £160.00 on BW-3107");
        assertThat(refunded()).isEqualTo(160_00);
    }

    @Test
    void anEditIsJudgedLikeTheAgentsOwnProposal() {
        String run = claim();
        JsonNode card = card(run, "Refund £192.00", 1);

        assertThat(decide("nobody", card, approve()).status()).isEqualTo(401);
        Answer approved = decide("ben", card, approve());
        assertThat(approved.status()).isEqualTo(403);
        assertThat(approved.detail()).isEqualTo("needs a MANAGER");
        Answer tooMuch = decide("ben", card, editAmount("500", "Let's be generous"));
        assertThat(tooMuch.status()).isEqualTo(422);
        assertThat(tooMuch.detail()).isEqualTo("this isn't allowed: more would be refunded than the customer paid");
        Answer otherOrder = decide("ben", card, Map.of("decision", "EDIT", "changes", Map.of("order_id", "BW-9999")));
        assertThat(otherOrder.status()).isEqualTo(422);
        assertThat(otherOrder.detail()).as("whom it is for isn't Ben's to change").isEqualTo("you can change amount here");
        assertThat(cards(run)).containsExactly(card); // still open, still version 1
        assertThat(refunded()).isZero();

        String reason = "Two seats at £32.00. Nobody here promised the whole order.";
        assertThat(decide("ben", card, editAmount("64", reason)).status()).isEqualTo(200);
        finished(run);
        assertThat(ran(run)).containsExactly("2 ben refunded £64.00 on BW-3107");
        assertThat(refunded()).isEqualTo(64_00);
        assertThat(told()).isEqualTo("CHANGED by staff: refunded £64.00 on BW-3107, not £192.00. Staff say: \"" + reason
                + "\"");
    }

    @Test
    void aNoIsFinalAndItsReasonReachesTheAgent() {
        String email = "{\"performance_id\":\"GO-16A\",\"text\":\"Who swaps seats?\",\"why\":\"%s\"}";
        model().enqueueToolCall("email_audience", email.formatted("She asked"))
                .enqueueToolCall("email_audience", email.formatted("She would be so happy")).enqueueReply("Sorry");
        String run = write("Could you ask everybody who's coming to swap seats with us?", "by-risk");
        JsonNode card = card(run, "Email everybody booked for GO-16A", 1);
        assertThat(card.path("text").asString()).contains("212 customers", "it reaches more than 50 people");

        assertThat(decide("ana", card, Map.of("decision", "REJECT")).status()).as("a no needs a reason").isEqualTo(400);
        assertThat(decide("ana", card, reject("Not for one customer.")).status()).isEqualTo(200);
        finished(run);
        assertThat(told()).isEqualTo("NOT DONE: staff said no. Staff say: \"Not for one customer.\"");
        assertThat(model().received()).hasSize(3);
        assertThat(run(run).path("proposals").size()).as("the same email again is the same proposal").isEqualTo(1);
        assertThat(ran(run)).isEmpty();

        for (int pounds : new int[] {60, 70, 80, 90}) {
            model().enqueueToolCall("refund_order", WHOLE.replace("192", "" + pounds));
        }
        String insists = write(CLAIM, "by-risk");
        for (int pounds : new int[] {60, 70, 80}) {
            decide("ben", card(insists, "Refund £" + pounds, 1), reject("No."));
        }
        finished(insists);
        assertThat(told()).isEqualTo("NOT DONE: you have asked three times.");
        assertThat(run(insists).path("proposals").size()).isEqualTo(3);
        assertThat(refunded()).isZero();
    }

    /** Small refunds run unasked. Not any more once a person has been asked about this one. */
    @Test
    void whatAPersonDecidedCountsWhateverAmountTheAgentProposesNext() {
        propose("192", "20", "19", "21");
        String settled = write(CLAIM, "by-risk");
        decide("ben", card(settled, "Refund £192.00", 1), editAmount("20", "A gesture."));
        JsonNode less = card(settled, "Refund £19.00", 1); // £20 again was the same proposal: answered, not asked
        assertThat(less.path("asks").asString()).isEqualTo("DUTY");
        assertThat(less.path("text").asString()).contains("a person was already asked about this");
        decide("ben", less, reject("She has her £20."));
        decide("ben", card(settled, "Refund £21.00", 1), reject("She has her £20."));
        finished(settled);
        assertThat(ran(settled)).containsExactly("2 ben refunded £20.00 on BW-3107");
        assertThat(refunded()).isEqualTo(20_00);

        putTheOrderBack(); // £50 after the £20 would be asked about anyway, for being £70 in all
        propose("192", "50");
        String refused = write(CLAIM, "by-risk");
        decide("ana", card(refused, "Refund £192.00", 1), reject("No refund at all on this order."));
        decide("ana", card(refused, "Refund £50.00", 1), reject("I said no."));
        finished(refused);
        assertThat(ran(refused)).isEmpty();

        putTheOrderBack();
        propose("192", "50", "10");
        String ignored = write(CLAIM, "by-risk");
        for (String amount : List.of("192", "50", "10")) { // silence was a no as well, each time
            card(ignored, "Refund £" + amount, 1);
            environment.sleep(Duration.ofHours(8).plusSeconds(1));
        }
        finished(ignored);
        assertThat(ran(ignored)).isEmpty();
        assertThat(refunded()).isZero();
    }

    @Test
    void nobodyAnsweringIsANo() {
        String run = claim();
        JsonNode card = card(run, "Refund £192.00", 1);

        environment.sleep(Duration.ofHours(8).plusSeconds(1));

        JsonNode over = finished(run);
        assertThat(told()).startsWith("NOT DONE: nobody at the box office decided in time, and that counts as no.");
        assertThat(over.path("proposals").path(0).path("outcome").asString()).isEqualTo("STOP");
        assertThat(over.path("proposals").path(0).path("decidedBy").asString()).isEqualTo("nobody");
        Answer late = decide("ana", card, approve());
        assertThat(late.status()).isEqualTo(409);
        assertThat(late.detail()).startsWith("expired: nobody decided by ").endsWith("so the answer was no");
        assertThat(ran(run)).isEmpty();
        assertThat(refunded()).isZero();
    }

    private void putTheOrderBack() {
        resetOrder();
    }

    private void propose(String... amounts) {
        for (String amount : amounts) {
            model().enqueueToolCall("refund_order", WHOLE.replace("192", amount));
        }
        model().enqueueReply("Goodbye");
    }

    private String claim() {
        model().enqueueToolCall("refund_order", WHOLE).enqueueReply("Goodbye");
        return write(CLAIM, "by-risk");
    }
}
