package com.agenticsystemdesign.routing.centre;

import com.agenticsystemdesign.routing.centre.Booking.Kind;
import com.agenticsystemdesign.routing.gateway.ToolDefinition;
import com.agenticsystemdesign.routing.route.Tool;
import com.agenticsystemdesign.routing.route.Tool.Result;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

/** The desk's four tools. Each route gets its own; only the two that cancel can change anything. */
final class CentreTools {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.UK);

    private final CentreDesk desk;

    CentreTools(CentreDesk desk) {
        this.desk = desk;
    }

    Tool centreInfo() {
        return new Tool(definition("centre_info", "Opening hours, prices or rules of the centre.", "topic",
                Map.of("type", "string", "enum", List.of("hours", "prices", "rules"))), false,
                (member, args) -> new Result(CentreDesk.INFORMATION.get(args.path("topic").asString()), null));
    }

    Tool cancelClass() {
        return cancel("cancel_class", "Cancel one of the member's own class bookings.", Kind.CLASS);
    }

    Tool cancelRoom() {
        return cancel("cancel_room", "Cancel one of the member's own room bookings.", Kind.ROOM);
    }

    /** The kind is fixed here, by the tool, and the member comes with the request: the model only picks a reference. */
    private Tool cancel(String name, String description, Kind kind) {
        return new Tool(definition(name, description, "ref",
                Map.of("type", "string", "description", "The booking reference")), true, (member, args) -> {
            String ref = args.path("ref").asString().strip();
            return desk.cancel(member, kind, ref)
                    .map(booking -> new Result("Cancelled " + booking.describe(), "cancelled " + booking.describe()))
                    .orElseGet(() -> new Result("Nothing was cancelled: this member has no active "
                            + kind.name().toLowerCase(Locale.ROOT) + " booking " + ref, null));
        });
    }

    Tool myPayments() {
        return new Tool(definition("my_payments", "The member's payments in one month.", "month",
                Map.of("type", "string", "description", "YYYY-MM")), false, (member, args) -> {
            YearMonth month = month(args.path("month").asString());
            String payments = desk.payments(member, month).stream()
                    .map(p -> "%s %s £%d".formatted(DATE.format(p.date()), p.what(), p.pounds()))
                    .collect(Collectors.joining("\n"));
            return new Result(payments.isEmpty() ? "No payments in " + month : payments, null);
        });
    }

    private static YearMonth month(String text) {
        try {
            return YearMonth.parse(text.strip());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("month must look like 2026-12, not " + text, e);
        }
    }

    private static ToolDefinition definition(String name, String description, String argument,
                                             Map<String, Object> type) {
        return new ToolDefinition(name, description, JSON.valueToTree(Map.of("type", "object",
                "properties", Map.of(argument, type), "required", List.of(argument))));
    }
}
