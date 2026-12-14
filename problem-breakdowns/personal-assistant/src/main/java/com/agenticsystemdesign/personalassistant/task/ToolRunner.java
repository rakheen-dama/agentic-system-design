package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.broker.ActionKind;
import com.agenticsystemdesign.personalassistant.broker.ActionProposal;
import com.agenticsystemdesign.personalassistant.browser.Browser;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.memory.Memory;
import com.agenticsystemdesign.personalassistant.world.WorldException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Runs one call the {@link ToolGate} allowed, inside the user's cell: reads go through the cell's broker session
 * (calendar, free/busy, pages) or the cell's memory; writes ({@code send_email}, {@code add_calendar_event}) are only
 * proposed to the broker, which holds them for the user's approval. A tool that fails returns an error result for the
 * model, never an exception.
 */
class ToolRunner {

    private final Cell cell;
    private final Browser browser;
    private final Supplier<Memory> memory;
    private final int searchK;

    ToolRunner(Cell cell, Browser browser, Supplier<Memory> memory, int searchK) {
        this.cell = cell;
        this.browser = browser;
        this.memory = memory;
        this.searchK = searchK;
    }

    ToolResult run(String taskId, String callId, String tool, JsonNode a) {
        try {
            return switch (tool) {
                case Tools.WEB_SEARCH -> browser.open(taskId, callId, "https://dine-finder.example/search?q="
                        + URLEncoder.encode(text(a, "query"), StandardCharsets.UTF_8));
                case Tools.BROWSER_OPEN -> browser.open(taskId, callId, text(a, "url"));
                case Tools.BROWSER_CLICK -> browser.click(taskId, callId, number(a, "element"));
                case Tools.BROWSER_TYPE -> browser.type(taskId, number(a, "element"), text(a, "text"));
                case Tools.READ_MORE -> browser.readMore(text(a, "ref"), number(a, "offset"));
                case Tools.GET_CALENDAR_EVENTS -> ToolResult.ok(lines(cell.broker()
                        .calendarEvents(time(a, "start"), time(a, "end")).stream()
                        .map(e -> e.title() + ": " + e.start() + " to " + e.end()
                                + (e.attendees().isEmpty() ? "" : ", with " + String.join(", ", e.attendees())))
                        .toList(), "No events between those times."));
                case Tools.CHECK_AVAILABILITY -> ToolResult.ok(lines(cell.broker()
                        .freeBusy(text(a, "person"), time(a, "start"), time(a, "end")).stream()
                        .map(b -> "busy " + b.start() + " to " + b.end()).toList(), text(a, "person")
                        + " is free for the whole time."));
                case Tools.SEARCH_MEMORY -> ToolResult.ok(Untrusted.wrap("notes", Map.of(), lines(memory.get()
                        .search(text(a, "query"), date(a, "from"), date(a, "to"), searchK).stream()
                        .map(n -> (n.happenedOn() == null ? "" : n.happenedOn() + " ") + n.title() + ": "
                                + n.excerpt() + (n.sourceTaskId() == null ? "" : " (task " + n.sourceTaskId() + ")"))
                        .toList(), "No notes match.")));
                case Tools.SEND_EMAIL -> ToolResult.proposed(cell.broker().propose(new ActionProposal(taskId, callId,
                        ActionKind.SEND_EMAIL, Map.of("to", text(a, "to"), "subject", text(a, "subject"),
                        "body", text(a, "body")))));
                case Tools.ADD_CALENDAR_EVENT -> ToolResult.proposed(cell.broker().propose(new ActionProposal(taskId,
                        callId, ActionKind.CREATE_EVENT, Map.of("title", text(a, "title"),
                        "start", time(a, "start").toString(), "end", time(a, "end").toString(),
                        "attendees", a.path("attendees").asString("")))));
                default -> ToolResult.error("There is no tool named '" + tool + "'.");
            };
        } catch (IllegalArgumentException | DateTimeException | WorldException e) {
            return ToolResult.error(tool + " failed: " + e.getMessage());
        }
    }

    private static String lines(java.util.List<String> lines, String none) {
        return lines.isEmpty() ? none : lines.stream().map(l -> "- " + l).collect(Collectors.joining("\n"));
    }

    private static String text(JsonNode a, String field) {
        return a.path(field).asString("").trim();
    }

    private static int number(JsonNode a, String field) {
        JsonNode v = a.path(field);
        return v.isIntegralNumber() ? v.intValue() : Integer.parseInt(v.asString("").trim());
    }

    /** An ISO time; a date-time without zone or a bare date is read as UTC. */
    private static Instant time(JsonNode a, String field) {
        String v = text(a, field);
        if (v.length() == 10) {
            return LocalDate.parse(v).atStartOfDay().toInstant(ZoneOffset.UTC);
        }
        return v.endsWith("Z") || v.matches(".*[+-]\\d\\d:\\d\\d$") ? Instant.parse(v)
                : LocalDateTime.parse(v).toInstant(ZoneOffset.UTC);
    }

    private static LocalDate date(JsonNode a, String field) {
        String v = text(a, field);
        return v.isEmpty() ? null : LocalDate.parse(v.substring(0, Math.min(10, v.length())));
    }
}
