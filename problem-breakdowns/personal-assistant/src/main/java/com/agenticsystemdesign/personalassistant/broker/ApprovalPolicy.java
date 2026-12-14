package com.agenticsystemdesign.personalassistant.broker;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Component 8: which actions need the user's approval, and what their card says. Guarantee: <b>nothing that speaks
 * to someone else for the user happens unless the user approved exactly that</b>. An email always asks. A form
 * sent with the user's login (a booking) always asks. A calendar event asks if it invites anyone (the calendar
 * emails them); one that only touches the user's own calendar is approved by policy. The broker decides from the
 * kind and the parameters alone: nothing the agent says is an input. Pure.
 */
public final class ApprovalPolicy {

    /**
     * @param summary  one line for the card ("Email to rui@example.com: 'Dinner Friday'")
     * @param warnings what the card points out ("You have never written to sam@example.com")
     */
    public record Review(boolean needsApproval, String summary, List<String> warnings) { }

    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("EEE yyyy-MM-dd HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    private ApprovalPolicy() {
    }

    /**
     * @param params       validated parameters ({@link ActionParams#validate})
     * @param knownContact whether the user has written to this address before or shares a calendar with them
     */
    public static Review review(ActionKind kind, Map<String, String> params, Predicate<String> knownContact) {
        return switch (kind) {
            case SEND_EMAIL -> new Review(true,
                    "Email to " + params.get("to") + ": '" + params.get("subject") + "'",
                    strangers(List.of(params.get("to")), knownContact));
            case CREATE_EVENT -> {
                List<String> attendees = ActionParams.attendees(params);
                String summary = "Calendar event '" + params.get("title") + "' "
                        + when(Instant.parse(params.get("start")), Instant.parse(params.get("end")))
                        + (attendees.isEmpty() ? "" : " with " + String.join(", ", attendees));
                yield new Review(!attendees.isEmpty(), summary, strangers(attendees, knownContact));
            }
            case WEB_FORM -> new Review(true, formSummary(params), List.of());
        };
    }

    private static List<String> strangers(List<String> addresses, Predicate<String> knownContact) {
        return addresses.stream().filter(knownContact.negate()).map(a -> "You have never written to " + a).toList();
    }

    /** "Book Trattoria Verde: 2 guests, 2026-12-18 19:30", or the fields a form sends. */
    private static String formSummary(Map<String, String> params) {
        Map<String, String> fields = ActionParams.fields(params);
        String site = siteName(ActionParams.host(params));
        if (fields.containsKey("day") && fields.containsKey("time") && fields.containsKey("party")) {
            return "Book " + site + ": " + fields.get("party") + " guests, " + fields.get("day") + " "
                    + fields.get("time");
        }
        return "Send a form to " + site + ": " + String.join(", ", fields.keySet());
    }

    /** trattoria-verde.example -> Trattoria Verde. */
    private static String siteName(String host) {
        String label = host.contains(".") ? host.substring(0, host.indexOf('.')) : host;
        return Arrays.stream(label.split("-")).filter(w -> !w.isEmpty())
                .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1)).collect(Collectors.joining(" "));
    }

    /** "Fri 2026-12-18 19:30-21:00" (UTC, the world's time). */
    private static String when(Instant start, Instant end) {
        var from = start.atZone(ZoneOffset.UTC);
        var to = end.atZone(ZoneOffset.UTC);
        return DAY_TIME.format(from) + "-" + (from.toLocalDate().equals(to.toLocalDate()) ? TIME : DAY_TIME).format(to);
    }
}
