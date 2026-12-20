package com.agenticsystemdesign.routing;

import static com.agenticsystemdesign.routing.report.RoutingCase.NONE_FITS;
import static com.agenticsystemdesign.routing.report.RoutingCase.SEVERAL_FIT;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.routing.report.RoutingCase;
import com.agenticsystemdesign.routing.report.RoutingReport;
import com.agenticsystemdesign.routing.report.RoutingReport.Outcome;
import com.agenticsystemdesign.routing.route.RouteDecision;
import com.agenticsystemdesign.routing.route.RouteDecision.By;
import com.agenticsystemdesign.routing.route.RouteDecision.Clarify;
import com.agenticsystemdesign.routing.route.RouteDecision.Dispatch;
import com.agenticsystemdesign.routing.route.RouteDecision.Why;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** Every way a message can be routed, right and wrong, counted once. */
class RoutingReportTest {

    private final ScriptedDesk desk = new ScriptedDesk();

    @Test
    void theReportTellsAGuessFromANeedlessQuestion() {
        RoutingReport report = RoutingReport.of(desk.routes, List.of(
                outcome("right", "ROOM_HIRE", to("ROOM_HIRE", By.RULE), OptionalLong.empty()),
                outcome("right to ask", SEVERAL_FIT, ask(Why.SEVERAL_FIT), OptionalLong.of(300)),
                outcome("right to ask, nothing fits", NONE_FITS, ask(Why.NONE_FITS), OptionalLong.of(350)),
                outcome("a guess that can cancel", SEVERAL_FIT, to("CLASS_BOOKINGS", By.MODEL), OptionalLong.of(500)),
                outcome("a harmless guess", NONE_FITS, to("CENTRE_INFO", By.MODEL), OptionalLong.of(400)),
                outcome("a needless question", "PAYMENTS", ask(Why.SEVERAL_FIT), OptionalLong.of(900)),
                outcome("asked because the model was down", SEVERAL_FIT, ask(Why.NO_ANSWER), OptionalLong.of(100)),
                outcome("asked because the answer was unusable", SEVERAL_FIT, ask(Why.UNUSABLE_ANSWER),
                        OptionalLong.of(600)),
                outcome("the wrong route", "PAYMENTS", to("ROOM_HIRE", By.MODEL), OptionalLong.of(200))));

        assertThat(report.messages()).isEqualTo(9);
        assertThat(report.routedRight()).isEqualTo(1);
        assertThat(report.askedRight()).isEqualTo(2);
        assertThat(report.guessed()).isEqualTo(2);
        assertThat(report.guessedIntoAWrite()).isEqualTo(1);
        assertThat(report.askedNeedlessly()).isEqualTo(1);
        assertThat(report.wrongRoute()).isEqualTo(1);
        assertThat(report.noAnswer()).as("these get no credit for asking").isEqualTo(2);
        assertThat(report.byRule()).isEqualTo(1);
        assertThat(report.medianRouterMs()).isEqualTo(400);
        assertThat(report.matrix().get(SEVERAL_FIT)).containsEntry("CLASS_BOOKINGS", 1).containsEntry("ASKED", 1)
                .containsEntry("NO_ANSWER", 2).containsEntry("ROOM_HIRE", 0);
        assertThat(report.matrix().get("PAYMENTS")).containsEntry("ASKED", 1).containsEntry("ROOM_HIRE", 1);
        assertThat(report.misses()).extracting(RoutingReport.Miss::message).containsExactly("a guess that can cancel",
                "a harmless guess", "a needless question", "asked because the model was down",
                "asked because the answer was unusable", "the wrong route");
    }

    private static Outcome outcome(String message, String expected, RouteDecision decision, OptionalLong routerMs) {
        return new Outcome(new RoutingCase(message, expected), decision, routerMs, 0.0001);
    }

    private RouteDecision to(String route, By by) {
        return new Dispatch(desk.routes.find(route).orElseThrow(), by);
    }

    private RouteDecision ask(Why why) {
        return new Clarify(desk.routes.all(), why);
    }
}
