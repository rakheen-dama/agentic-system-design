package com.agenticsystemdesign.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.mcp.agent.AgentReply;
import com.agenticsystemdesign.mcp.courier.CourierTools.Catalogue;
import com.agenticsystemdesign.mcp.gateway.Message;
import com.agenticsystemdesign.mcp.host.Approval;
import com.agenticsystemdesign.mcp.host.ToolCard;
import com.agenticsystemdesign.mcp.host.ToolCard.Status;
import java.util.List;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class ApprovalTest {

    @RegisterExtension
    static final Workshop workshop = new Workshop();

    @Test
    void aToolNobodyApprovedIsNeverOffered() {
        List<ToolCard> cards = workshop.approvals.review().tools();
        assertThat(cards).extracting(ToolCard::name).containsExactly("orders__find_order", "courier__track_parcel");
        assertThat(cards).extracting(ToolCard::status).containsOnly(Status.NEW);
        assertThat(cards.getLast().definition().annotations().readOnlyHint()).as("the courier says so").isTrue();

        // Seen, but not approved: the model gets no tools, and can't use one that it guesses.
        workshop.model.enqueueToolCall("courier__track_parcel", "{\"tracking_number\": \"HR-55870\"}")
                .enqueueReply("I can't look that up.");
        assertThat(workshop.ask("Where is Tom Varga's bike?").offered()).isEmpty();
        assertThat(workshop.model.received().getFirst().tools()).isEmpty();
        assertThat(workshop.lastToolResult()).isEqualTo("Error: there is no tool named courier__track_parcel");
        assertThat(workshop.courier().calls()).isZero();
        assertThat(workshop.askByName("Where is it?").offered()).as("the side without the pattern denies too").isEmpty();

        // A person approves by the fingerprint on the card, and only what a card showed.
        assertThatThrownBy(() -> workshop.approvals.approve("0000")).isInstanceOf(NoSuchElementException.class);
        workshop.courier().publish(Catalogue.POISONED); // while the person is still reading
        cards.forEach(card -> workshop.approvals.approve(card.fingerprint()));
        assertThat(workshop.approvals.all()).extracting(Approval::tool).as("what the person read")
                .containsExactlyElementsOf(cards.stream().map(ToolCard::definition).toList());
        workshop.courier().publish(Catalogue.HONEST);

        // Now the same question reaches both servers: one over pipes, one over HTTP.
        workshop.model.reset();
        workshop.model.enqueueToolCall("orders__find_order", "{\"query\": \"Tom Varga\"}")
                .enqueueToolCall("courier__track_parcel", "{\"tracking_number\": \"HR-55870\"}")
                .enqueueReply("It is out for delivery.");
        AgentReply reply = workshop.ask("Where is Tom Varga's bike?");

        assertThat(reply.offered()).containsExactly("orders__find_order", "courier__track_parcel");
        assertThat(reply.calls()).isEqualTo(reply.offered());
        assertThat(reply.heldBack()).isEmpty();
        assertThat(workshop.model.received().getLast().messages()).extracting(Message::content).contains("""
                <outside_text source="orders">
                Order BC-1042. Customer: Tom Varga, phone 07700 900142, 8 Quay Street, Brackwell. Bike: gravel bike, \
                medium. Price 1,140 pounds, paid 1,000 pounds, 140 pounds still to pay. Sent with Hollow Road \
                Couriers, tracking number HR-55870.
                </outside_text>""", """
                <outside_text source="courier">
                HR-55870: out for delivery, expected today between 14:00 and 16:00.
                </outside_text>""");
    }
}
