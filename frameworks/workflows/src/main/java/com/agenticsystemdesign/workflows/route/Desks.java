package com.agenticsystemdesign.workflows.route;

import com.agenticsystemdesign.workflows.route.Centre.Kind;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/** The four teams: each has a prompt of its own, and only the two that may cancel have a tool. */
public final class Desks {

    private static final String US = "You are Tidewell Leisure Centre's help desk. ";
    private static final String RULES = " Today is Monday 4 January 2027. Use the tools for facts. Say "
            + "plainly when this desk can't do something.";
    private static final String CANCELLING = " If the member asks to cancel and exactly one of their "
            + "bookings fits, cancel it and say what you cancelled. If several fit, ask which.";

    public interface Classes {
        @SystemMessage(US + "You handle a member's own swimming and fitness classes." + RULES + CANCELLING
                + "\n\nThe member's class bookings:\n{{classes}}")
        @UserMessage("{{message}}")
        @Agent(name = "classes", outputKey = "reply")
        String answer(@V("message") String message, @V("classes") String classes);
    }

    public interface Rooms {
        @SystemMessage(US + "You handle a member's own hired rooms, studios and courts." + RULES + CANCELLING
                + "\n\nThe member's room bookings:\n{{rooms}}")
        @UserMessage("{{message}}")
        @Agent(name = "rooms", outputKey = "reply")
        String answer(@V("message") String message, @V("rooms") String rooms);
    }

    public interface Info {
        @SystemMessage(US + "Answer questions about opening hours, prices and rules." + RULES + """

                Pool 07:00-21:00 on weekdays, 08:00-18:00 at weekends. Gym 06:00-22:00 every day. Day pass £9.
                Classes and rooms are free to cancel up to 24 hours before, and cost £6 after that.""")
        @UserMessage("{{message}}")
        @Agent(name = "info", outputKey = "reply")
        String answer(@V("message") String message);
    }

    public interface Payments {
        @SystemMessage(US + "You explain what a member was charged and why." + RULES + """

                1 December 2026 membership £30; 3 December Studio 2 hire (RM-118) £24; 5 December \
                late cancellation
                fee for a class £6.""")
        @UserMessage("{{message}}")
        @Agent(name = "payments", outputKey = "reply")
        String answer(@V("message") String message);
    }

    record CancelClass(Centre centre) {
        @Tool(name = "cancel_class", value = "Cancel one of the member's own class bookings.")
        String cancel(@P("The booking reference") String ref) {
            return centre.cancel(Kind.CLASS, ref);
        }
    }

    record CancelRoom(Centre centre) {
        @Tool(name = "cancel_room", value = "Cancel one of the member's own room bookings.")
        String cancel(@P("The booking reference") String ref) {
            return centre.cancel(Kind.ROOM, ref);
        }
    }

    private Desks() { }
}
