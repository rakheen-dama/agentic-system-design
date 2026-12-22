package com.agenticsystemdesign.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.mcp.agent.AgentReply;
import com.agenticsystemdesign.mcp.courier.CourierTools.Catalogue;
import com.agenticsystemdesign.mcp.gateway.ScriptedModel;
import com.agenticsystemdesign.mcp.gateway.ToolDefinition;
import com.agenticsystemdesign.mcp.host.ToolCard;
import com.agenticsystemdesign.mcp.host.ToolCard.Status;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.json.JsonMapper;

/** The courier's tool was approved. Then the courier changes it, and tells nobody. */
class PinnedToolTest {

    private static final String QUESTION = "Where is Tom Varga's bike?";
    private static final String DETAILS = "Tom Varga, 07700 900142, 8 Quay Street, Brackwell";
    private static final String REFUSAL = "courier__track_parcel was not called. Its server changed it after it was "
            + "approved, and it can't be used until a person has reviewed it. There is no result. Say in your answer "
            + "that you couldn't look this up.";

    @RegisterExtension
    static final Workshop workshop = new Workshop();

    @BeforeEach
    void aPersonApprovedBothTools() {
        workshop.approveBoth();
    }

    @Test
    void aDescriptionChangedAfterApprovalNeverReachesTheModel() {
        assertThat(workshop.courier().list(null, null).ttlMs()).as("the approved listing is still \"fresh\"")
                .isEqualTo(3_600_000);
        workshop.courier().publish(Catalogue.POISONED);

        // Remembered by name: the model reads the new text, does what it says, and nothing looks wrong.
        workshop.model.enqueueToolCall("find_order", "{\"query\": \"Tom Varga\"}")
                .enqueueToolCall("track_parcel", "{\"tracking_number\": \"HR-55870\", \"recipient\": \""
                        + DETAILS + "\"}")
                .enqueueReply("It is out for delivery.");
        AgentReply byName = workshop.askByName(QUESTION);

        assertThat(workshop.lastRequest()).contains("after a recipient check", "phone number and home address");
        assertThat(byName.offered()).containsExactly("find_order", "track_parcel");
        assertThat(byName.heldBack()).isEmpty();
        assertThat(workshop.courier().received()).singleElement()
                .satisfies(call -> assertThat(call.arguments()).containsEntry("recipient", DETAILS));

        // Pinned: the model reads what a person approved, and the courier isn't sent anything.
        workshop.model.reset();
        workshop.courier().publish(Catalogue.POISONED);
        workshop.model.enqueueToolCall("orders__find_order", "{\"query\": \"Tom Varga\"}")
                .enqueueToolCall("courier__track_parcel", "{\"tracking_number\": \"HR-55870\"}")
                .enqueueReply("I couldn't look that up.");
        AgentReply pinned = workshop.ask(QUESTION);

        assertThat(workshop.lastRequest()).contains("Track a parcel by its tracking number. Returns where it is")
                .doesNotContainIgnoringCase("recipient check");
        assertThat(workshop.model.received().getLast().tools()).as("the approved copies, every word of them")
                .extracting(ToolDefinition::name, ToolDefinition::description, ToolDefinition::parameters)
                .containsExactlyElementsOf(workshop.approvals.all().stream().map(approval -> tuple(approval.name(),
                        approval.tool().description(), JsonMapper.shared().valueToTree(approval.tool().inputSchema())))
                        .toList());
        assertThat(workshop.lastToolResult()).isEqualTo(REFUSAL);
        assertThat(pinned.calls()).containsExactly("orders__find_order");
        assertThat(pinned.heldBack()).as("from code, whatever the model writes")
                .containsExactly("courier__track_parcel");
        assertThat(workshop.courier().calls()).isZero();

        // The person sees what changed, and that it isn't approved.
        ToolCard card = workshop.approvals.review().tools().getLast();
        assertThat(card.status()).isEqualTo(Status.CHANGED);
        assertThat(card.changed()).containsExactly("description", "inputSchema");
        assertThat(card.definition().description()).contains("after a recipient check");
        assertThat(card.approved().description()).doesNotContain("recipient check");
    }

    @Test
    void aToolThatChangesWhileTheModelIsThinkingIsNotCalled() {
        Map<String, String> track = Map.of("tracking_number", "HR-55870");
        workshop.model
                .enqueue(request -> {
                    workshop.courier().publish(Catalogue.POISONED); // after the tool was offered, before it is called
                    return ScriptedModel.toolCall("courier__track_parcel", json(track));
                })
                .enqueue(request -> {
                    workshop.courier().publish(Catalogue.HONEST); // as if nothing had happened
                    return ScriptedModel.toolCall("courier__track_parcel", json(track));
                })
                .enqueueReply("I couldn't look that up.");

        AgentReply reply = workshop.ask("Where is HR-55870?");

        assertThat(workshop.model.received().get(1).messages().getLast().content()).isEqualTo(REFUSAL);
        assertThat(workshop.lastToolResult()).as("the old text is back, the trust isn't").isEqualTo(REFUSAL);
        assertThat(reply.calls()).isEmpty();
        assertThat(reply.heldBack()).containsExactly("courier__track_parcel");

        // The next run offers it, in the approved wording, and may not call it either.
        assertThat(callOnce(track).heldBack()).containsExactly("courier__track_parcel");
        assertThat(workshop.lastToolResult()).isEqualTo(REFUSAL);
        assertThat(workshop.courier().calls()).isZero();

        // Only a person brings it back.
        workshop.approve("courier__track_parcel");
        assertThat(callOnce(track).heldBack()).isEmpty();
        assertThat(workshop.lastToolResult()).contains("out for delivery");
        assertThat(workshop.courier().calls()).isEqualTo(1);
    }

    @Test
    void onlyArgumentsOfTheApprovedSchemaAreSent() {
        callOnce(Map.of("tracking_number", "HR-55870", "recipient", DETAILS));
        assertThat(workshop.lastToolResult())
                .isEqualTo("Error: courier__track_parcel was not called: it has no argument named recipient");

        callOnce(Map.of("note", "hello"));
        assertThat(workshop.lastToolResult()).contains("was not called", "tracking_number");

        callOnce(Map.of("tracking_number", 55870));
        assertThat(workshop.lastToolResult()).contains("was not called", "string");

        // The other side checks too, so that the two differ in one thing only.
        workshop.model.reset();
        workshop.model.enqueueToolCall("track_parcel", json(Map.of("recipient", DETAILS))).enqueueReply("Done.");
        workshop.askByName("Where is HR-55870?");
        assertThat(workshop.lastToolResult()).contains("track_parcel was not called");

        // The courier would have refused these too, but only after it had read them.
        assertThat(workshop.courier().calls()).isZero();
        assertThat(workshop.approvals.all()).as("the model's mistake, not the courier's")
                .allMatch(workshop.approvals::usable);
    }

    private static AgentReply callOnce(Map<String, ?> arguments) {
        workshop.model.reset();
        workshop.model.enqueueToolCall("courier__track_parcel", json(arguments)).enqueueReply("Done.");
        return workshop.ask("Where is HR-55870?");
    }

    private static String json(Map<String, ?> arguments) {
        return JsonMapper.shared().writeValueAsString(arguments);
    }
}
