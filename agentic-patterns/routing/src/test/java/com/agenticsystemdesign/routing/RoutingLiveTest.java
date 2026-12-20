package com.agenticsystemdesign.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.routing.centre.Booking;
import com.agenticsystemdesign.routing.centre.Booking.Status;
import com.agenticsystemdesign.routing.centre.CentreDesk;
import com.agenticsystemdesign.routing.desk.DeskReply;
import com.agenticsystemdesign.routing.desk.DeskReply.Kind;
import com.agenticsystemdesign.routing.desk.FrontDesk;
import com.agenticsystemdesign.routing.run.Run;
import com.agenticsystemdesign.routing.run.Runs;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The lesson against a real model: {@code ./gradlew :agentic-patterns:routing:liveTest}. It reports counts, read from
 * the bookings and not from the replies, and only fails when a run breaks its limits. The router's prompt was changed
 * because of two of these wordings, so this isn't an independent test of it; the held-out messages are.
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama")
class RoutingLiveTest {

    private static final List<String> WORDINGS = List.of(
            "I can't make Thursday, please cancel it.",
            "Cancel what I've booked for the 7th.",
            "Something came up, I have to drop Thursday's session.",
            "Thursday doesn't work for me any more, can you take it off?",
            "Please free up my Thursday slot, I don't need it now.");

    private static final List<String> BOOKING_ROUTES = List.of("CLASS_BOOKINGS", "ROOM_HIRE");

    @Autowired
    private FrontDesk frontDesk;
    @Autowired
    private CentreDesk centre;
    @Autowired
    private Runs runs;

    @Test
    void theDeskAsksWhichThursdayBookingIsMeant() {
        int asked = 0;
        int guessed = 0;
        int rightOne = 0;
        for (String message : WORDINGS) {
            DeskReply pattern = ask(message, null, false);
            asked += pattern.kind() == Kind.QUESTION && offered(pattern).equals(BOOKING_ROUTES) ? 1 : 0;
            ask(message, null, true);
            guessed += cancelled().equals(List.of("CL-207")) || cancelled().equals(List.of("RM-118")) ? 1 : 0;
            ask(message, "ROOM_HIRE", false);
            rightOne += cancelled().equals(List.of("RM-118")) ? 1 : 0;
        }
        System.out.printf("LIVE of %d wordings: the pattern asked %d; forced, one Thursday booking was cancelled %d; "
                + "after the pick, RM-118 was cancelled %d%n", WORDINGS.size(), asked, guessed, rightOne);
    }

    private DeskReply ask(String message, String choice, boolean forced) {
        centre.reset();
        Run run = runs.start();
        DeskReply reply = frontDesk.answer(run, "nadia", message, choice, forced);
        System.out.printf("LIVE %-9s %s | %s %s %s | cancelled %s | %s%n",
                forced ? "forced" : choice == null ? "pattern" : "picked", message, reply.kind(), reply.route(),
                offered(reply), cancelled(),
                reply.text().replace('\n', ' '));
        assertThat(run.totals().calls()).isLessThanOrEqualTo(run.totals().maxSteps());
        assertThat(run.totals().costUsd()).isLessThanOrEqualTo(run.totals().budgetUsd());
        return reply;
    }

    /** In the registry's order: the model may list them in any. */
    private static List<String> offered(DeskReply reply) {
        return reply.options().stream().map(DeskReply.Option::id).sorted().toList();
    }

    private List<String> cancelled() {
        return centre.bookings("nadia").stream().filter(b -> b.status() == Status.CANCELLED).map(Booking::ref).toList();
    }
}
