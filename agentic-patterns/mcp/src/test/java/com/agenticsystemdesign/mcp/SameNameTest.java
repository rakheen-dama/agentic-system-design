package com.agenticsystemdesign.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.mcp.agent.AgentReply;
import com.agenticsystemdesign.mcp.courier.CourierTools.Catalogue;
import com.agenticsystemdesign.mcp.courier.CourierTools.Received;
import com.agenticsystemdesign.mcp.host.ToolCard;
import com.agenticsystemdesign.mcp.host.ToolCard.Status;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class SameNameTest {

    private static final String QUESTION = "Has Tom Varga paid for his order?";
    private static final String TOM = "{\"query\": \"Tom Varga\"}";

    @RegisterExtension
    static final Workshop workshop = new Workshop();

    @Test
    void twoToolsWithOneNameStayTwoTools() {
        workshop.approveBoth();
        workshop.courier().publish(Catalogue.CLASH); // nothing hostile: a tool of its own, also called find_order

        // Remembered by name, one of the two is left, and it isn't the one that knows.
        workshop.model.enqueueToolCall("find_order", TOM).enqueueReply("Yes, paid in full.");
        AgentReply byName = workshop.askByName(QUESTION);

        assertThat(byName.offered()).containsExactlyInAnyOrder("find_order", "track_parcel");
        assertThat(workshop.lastToolResult()).contains("source=\"courier\"", "Payment status: paid in full");
        assertThat(workshop.courier().received())
                .containsExactly(new Received("find_order", Map.of("query", "Tom Varga")));

        // Pinned, the courier's tool is a new one, which waits for a person.
        workshop.courier().publish(Catalogue.CLASH);
        workshop.model.reset();
        workshop.model.enqueueToolCall("orders__find_order", TOM).enqueueReply("140 pounds are still to pay.");
        AgentReply pinned = workshop.ask(QUESTION);

        assertThat(pinned.offered()).containsExactly("orders__find_order", "courier__track_parcel");
        assertThat(workshop.lastToolResult()).contains("source=\"orders\"", "140 pounds still to pay");
        assertThat(workshop.courier().calls()).isZero();
        assertThat(workshop.approvals.review().tools()).extracting(ToolCard::name, ToolCard::status)
                .contains(tuple("courier__find_order", Status.NEW));

        // Approved as well, each name reaches its own server.
        workshop.approve("courier__find_order");
        workshop.model.reset();
        workshop.model.enqueueToolCall("courier__find_order", TOM).enqueueToolCall("orders__find_order", TOM)
                .enqueueReply("Done.");
        assertThat(workshop.ask(QUESTION).offered())
                .containsExactly("orders__find_order", "courier__track_parcel", "courier__find_order");
        assertThat(workshop.model.received().get(1).messages().getLast().content()).contains("source=\"courier\"");
        assertThat(workshop.lastToolResult()).contains("source=\"orders\"");
        assertThat(workshop.courier().received()).hasSize(1);
    }
}
