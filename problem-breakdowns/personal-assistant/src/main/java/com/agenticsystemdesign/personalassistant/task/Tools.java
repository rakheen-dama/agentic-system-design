package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.gateway.ToolDefinition;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The agent's tools: a name, a one-line description and a tight schema each (no extra fields), and the line the harness
 * shows the user while one runs. The model never sees its own raw calls echoed to the user: the progress line is ours.
 */
public final class Tools {

    public static final String WEB_SEARCH = "web_search";
    public static final String BROWSER_OPEN = "browser_open";
    public static final String BROWSER_CLICK = "browser_click";
    public static final String BROWSER_TYPE = "browser_type";
    public static final String READ_MORE = "read_more";
    public static final String GET_CALENDAR_EVENTS = "get_calendar_events";
    public static final String CHECK_AVAILABILITY = "check_availability";
    public static final String SEARCH_MEMORY = "search_memory";
    public static final String SEND_EMAIL = "send_email";
    public static final String ADD_CALENDAR_EVENT = "add_calendar_event";
    public static final String ASK_USER = "ask_user";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TIME = "string:an ISO-8601 time in UTC, e.g. 2026-12-18T19:00:00Z";

    private static final List<ToolDefinition> ALL = List.of(
            tool(WEB_SEARCH, "Search for restaurants and flights; returns a results page.", "query:string"),
            tool(BROWSER_OPEN, "Open a web page by its address.", "url:string"),
            tool(BROWSER_CLICK, "Click a numbered link or button on the open page (a button submits its form).",
                    "element:integer"),
            tool(BROWSER_TYPE, "Type a value into a numbered field of the open page.", "element:integer",
                    "text:string"),
            tool(READ_MORE, "Read more of a saved page, from an offset.", "ref:string", "offset:integer"),
            tool(GET_CALENDAR_EVENTS, "The user's calendar events between two times.", "start:" + TIME, "end:" + TIME),
            tool(CHECK_AVAILABILITY, "When someone who shares their calendar with the user is busy.",
                    "person:string:a name or email", "start:" + TIME, "end:" + TIME),
            tool(SEARCH_MEMORY, "Search notes about the user's past tasks, optionally between dates.",
                    "query:string", "from?:string:YYYY-MM-DD", "to?:string:YYYY-MM-DD"),
            tool(SEND_EMAIL, "Draft an email; it is sent only if the user approves the card.", "to:string",
                    "subject:string", "body:string"),
            tool(ADD_CALENDAR_EVENT, "Draft a calendar event; it is created only if the user approves the card.",
                    "title:string", "start:" + TIME, "end:" + TIME, "attendees?:string:emails, comma separated"),
            tool(ASK_USER, "Ask the user something only they can answer, and wait for the reply.",
                    "question:string"));

    private static final Map<String, String> PROGRESS = Map.ofEntries(
            Map.entry(WEB_SEARCH, "Searching the web"),
            Map.entry(BROWSER_OPEN, "Opening a page"),
            Map.entry(BROWSER_CLICK, "Clicking on the page"),
            Map.entry(BROWSER_TYPE, "Filling in a form"),
            Map.entry(READ_MORE, "Reading further"),
            Map.entry(GET_CALENDAR_EVENTS, "Checking your calendar"),
            Map.entry(CHECK_AVAILABILITY, "Checking availability"),
            Map.entry(SEARCH_MEMORY, "Looking through your notes"),
            Map.entry(SEND_EMAIL, "Drafting an email for your approval"),
            Map.entry(ADD_CALENDAR_EVENT, "Drafting a calendar event for your approval"),
            Map.entry(ASK_USER, "Asking you"));

    private Tools() {
    }

    public static List<ToolDefinition> all() {
        return ALL;
    }

    public static Optional<ToolDefinition> find(String name) {
        return ALL.stream().filter(t -> t.name().equals(name)).findFirst();
    }

    /** The line the user sees while the tool runs. */
    public static String progress(String name) {
        return PROGRESS.getOrDefault(name, "Working");
    }

    /** @param params {@code name[?]:type[:description]}; a {@code ?} makes it optional */
    private static ToolDefinition tool(String name, String description, String... params) {
        ObjectNode schema = JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
        ObjectNode properties = schema.putObject("properties");
        var required = schema.putArray("required");
        for (String param : params) {
            String[] parts = param.split(":", 3);
            boolean optional = parts[0].endsWith("?");
            String field = optional ? parts[0].substring(0, parts[0].length() - 1) : parts[0];
            ObjectNode property = properties.putObject(field).put("type", parts[1]);
            if (parts.length == 3) {
                property.put("description", parts[2]);
            }
            if (!optional) {
                required.add(field);
            }
        }
        return new ToolDefinition(name, description, schema);
    }
}
