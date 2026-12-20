package com.agenticsystemdesign.routing;

import static com.agenticsystemdesign.routing.ScriptedDesk.run;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.routing.centre.Booking;
import com.agenticsystemdesign.routing.centre.Booking.Status;
import com.agenticsystemdesign.routing.desk.DeskReply;
import com.agenticsystemdesign.routing.desk.DeskReply.Kind;
import com.agenticsystemdesign.routing.gateway.ScriptedModel;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What a handler can do when it, or the router before it, gets things wrong. */
class RouteHandlerTest {

    private final ScriptedDesk desk = new ScriptedDesk();

    @Test
    void aReadOnlyRouteHasNoWayToCancelABooking() {
        // Nadia's message went to the information route. The model tries to cancel her own booking all the same, with a
        // call that would work if tools were looked up in one shared list.
        assertThat(desk.routes.find("CENTRE_INFO").orElseThrow().canWrite()).isFalse();
        desk.model.respondWith(request -> ScriptedModel.toolCall("cancel_class", "{\"ref\": \"CL-207\"}"));

        DeskReply reply = desk.nadia(run(), "Cancel my swim on Thursday for me.", "CENTRE_INFO");

        assertThat(desk.model.received().get(1).messages().getLast().content())
                .isEqualTo("Error: there is no tool named cancel_class");
        assertThat(reply.kind()).as("three errors, and it is stopped").isEqualTo(Kind.STOPPED);
        assertThat(reply.modelCalls()).isEqualTo(3);
        assertThat(reply.changes()).isEmpty();
        assertThat(desk.centre.bookings("nadia")).extracting(Booking::status).containsOnly(Status.ACTIVE);
    }

    @Test
    void theOneWriteChecksForItselfWhatItCancels() {
        assertThat(changes("cancel_room", "RM-121", "ROOM_HIRE")).as("Tom's room").isEmpty();
        assertThat(changes("cancel_class", "RM-118", "CLASS_BOOKINGS")).as("a room, not a class").isEmpty();
        assertThat(changes("cancel_room", "RM", "ROOM_HIRE")).as("a part of a reference").isEmpty();
        assertThat(desk.centre.bookings("nadia")).extracting(Booking::status).containsOnly(Status.ACTIVE);
        assertThat(desk.centre.bookings("tom")).extracting(Booking::status).containsOnly(Status.ACTIVE);

        assertThat(changes("cancel_room", "RM-118", "ROOM_HIRE")).hasSize(1);
        assertThat(changes("cancel_room", "RM-118", "ROOM_HIRE")).as("a second time").isEmpty();
    }

    /** What really changed. The model says "Done!" every time. */
    private List<String> changes(String tool, String ref, String route) {
        desk.model.enqueueToolCall(tool, "{\"ref\": \"" + ref + "\"}").enqueueReply("Done!");
        return desk.nadia(run(), "Cancel it.", route).changes();
    }
}
