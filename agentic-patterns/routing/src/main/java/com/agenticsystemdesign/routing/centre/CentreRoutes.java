package com.agenticsystemdesign.routing.centre;

import com.agenticsystemdesign.routing.centre.Booking.Kind;
import com.agenticsystemdesign.routing.route.Route;
import com.agenticsystemdesign.routing.route.RouteRegistry;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The help desk's four routes, each with its own prompt, facts, tools and model settings. */
@Configuration(proxyBeanMethods = false)
public class CentreRoutes {

    private static final Function<String, String> NO_FACTS = member -> "";

    private static final String CANCELLING = " If the member asks to cancel and exactly one of their bookings fits,"
            + " cancel it and say what you cancelled. If several fit, ask which.";

    @Bean
    public RouteRegistry routes(CentreDesk desk) {
        CentreTools tools = new CentreTools(desk);
        return new RouteRegistry(List.of(
                new Route("CENTRE_INFO", "opening hours, prices and rules",
                        "opening hours, prices and rules; nothing about one member's bookings",
                        List.of("Is the sauna open on Mondays?", "How much is a guest pass?"),
                        null,
                        instructions("Answer questions about opening hours, prices and rules."), NO_FACTS,
                        List.of(tools.centreInfo()), false, 300),
                new Route("CLASS_BOOKINGS", "your class bookings",
                        "see or cancel a member's own swimming and fitness classes",
                        List.of("Which day is my spin class?", "Please take me out of aqua aerobics."),
                        cancels("CL", "class"),
                        instructions("You handle a member's own swimming and fitness classes.") + CANCELLING,
                        bookings(desk, Kind.CLASS), List.of(tools.cancelClass()), false, 300),
                new Route("ROOM_HIRE", "your room hire",
                        "see or cancel a member's own hired rooms, studios and courts",
                        List.of("When is my squash court booked?", "Please cancel the meeting room I hired."),
                        cancels("RM", "room"),
                        instructions("You handle a member's own hired rooms, studios and courts.") + CANCELLING,
                        bookings(desk, Kind.ROOM), List.of(tools.cancelRoom()), false, 300),
                new Route("PAYMENTS", "a payment",
                        "explain what a member was charged and why",
                        List.of("What is this £12 charge?", "Show me my payments for October."),
                        null,
                        instructions("You explain what a member was charged and why."), NO_FACTS,
                        List.of(tools.myPayments()), true, 2_048))); // explaining a sum is worth some thinking
    }

    private static String instructions(String job) {
        return "You are Tidewell Leisure Centre's help desk. " + job + " Today is "
                + DateTimeFormatter.ofPattern("EEEE d MMMM uuuu", Locale.UK).format(CentreDesk.TODAY)
                + ". Use the tools for facts. Say plainly when this desk can't do something.";
    }

    /** A cancellation by reference and nothing else. "My room CL-207" is a slip, and only the member can resolve it. */
    private static Pattern cancels(String prefix, String noun) {
        return Pattern.compile("(please\\s+)?cancel\\s+(my\\s+(booking|" + noun + ")\\s+)?" + prefix
                + "-\\d+(\\s+please)?[.!]?", Pattern.CASE_INSENSITIVE);
    }

    /**
     * The bookings go into the prompt because a 4B model often doesn't look them up. Only this kind: the handler can't
     * see that the member has another booking on the same day, so it can't know that a message was ambiguous.
     */
    private static Function<String, String> bookings(CentreDesk desk, Kind kind) {
        return member -> "\n\nThe member's " + kind.name().toLowerCase(Locale.ROOT) + " bookings:\n"
                + desk.active(member, kind).stream().map(booking -> "- " + booking.describe())
                        .reduce((a, b) -> a + "\n" + b).orElse("None");
    }
}
