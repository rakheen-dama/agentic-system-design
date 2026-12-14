package com.agenticsystemdesign.personalassistant.browser;

import com.agenticsystemdesign.personalassistant.task.Untrusted;
import com.agenticsystemdesign.personalassistant.broker.WebRequest;
import com.agenticsystemdesign.personalassistant.broker.WebResponse;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.task.TaskStore;
import com.agenticsystemdesign.personalassistant.task.ToolResult;
import java.util.HashMap;
import java.util.Map;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 7, the browser half: one page per task, in the user's database ({@code browser_state}). It has no network
 * client: every page comes through the broker's egress ({@code cell.broker().fetch}), which loads allowlisted hosts with
 * GET and turns a form submit into an action awaiting the user's approval. A page goes into the model's context only
 * wrapped in {@code <page>} and cut at {@code agent.context.page-chars}; the whole page is saved as an artifact that
 * {@code read_more} pages through.
 */
public class Browser {

    private static final TypeReference<Map<String, String>> TYPED = new TypeReference<>() { };

    private record State(PageView.Page page, Map<String, String> typed) { }

    private final Cell cell;
    private final TaskStore store;
    private final JsonMapper json;
    private final int pageChars;

    public Browser(Cell cell, TaskStore store, JsonMapper json, int pageChars) {
        this.cell = cell;
        this.store = store;
        this.json = json;
        this.pageChars = pageChars;
    }

    public ToolResult open(String taskId, String callId, String url) {
        return send(taskId, callId, WebRequest.get(url));
    }

    /** A link opens its address; a button submits its form. */
    public ToolResult click(String taskId, String callId, int n) {
        State state = state(taskId);
        PageView.Element e = state.page().element(n);
        return switch (e.kind()) {
            case "link" -> open(taskId, callId, e.href());
            case "button" -> send(taskId, callId, PageView.submit(state.page(), e, state.typed()));
            default -> ToolResult.error("[" + n + "] is a field: use browser_type, then click its form's button.");
        };
    }

    public ToolResult type(String taskId, int n, String text) {
        State state = state(taskId);
        PageView.Element e = state.page().element(n);
        if (!e.kind().equals("input") && !e.kind().equals("select")) {
            return ToolResult.error("[" + n + "] is a " + e.kind() + ", not a field.");
        }
        if (e.kind().equals("select") && !e.options().contains(text)) {
            return ToolResult.error("[" + n + "] takes one of: " + String.join(", ", e.options()) + ".");
        }
        Map<String, String> typed = new HashMap<>(state.typed());
        typed.put(Integer.toString(n), text);
        cell.jdbc().sql("update browser_state set typed = cast(:t as jsonb), updated_at = now() where task_id = :id")
                .param("t", json.writeValueAsString(typed)).param("id", taskId).update();
        return ToolResult.ok("Typed \"" + text + "\" into [" + n + "] " + e.name() + ". Click the form's button "
                + "to send it.");
    }

    public ToolResult readMore(String ref, int offset) {
        return store.readArtifact(ref, offset, pageChars)
                .map(text -> ToolResult.ok(wrap(Map.of("ref", ref, "offset", String.valueOf(offset)), text,
                        more(ref, offset, text))))
                .orElseGet(() -> ToolResult.error("There is no saved page " + ref + "."));
    }

    private ToolResult send(String taskId, String callId, WebRequest request) {
        WebResponse response = cell.broker().fetch(taskId, callId, request);
        return switch (response.outcome()) {
            case HELD -> ToolResult.proposed(response.held());
            case REFUSED -> ToolResult.error("Refused: " + response.reason());
            case PAGE -> show(taskId, response);
        };
    }

    private ToolResult show(String taskId, WebResponse response) {
        PageView.Page page = PageView.read(response.url(), response.html());
        String whole = page.render();
        String ref = store.saveArtifact(taskId, page.url(), whole);
        var structure = new PageView.Page(page.url(), page.title(), page.elements(), page.forms(), "");
        cell.jdbc().sql("""
                        insert into browser_state (task_id, url, artifact_ref, elements, typed)
                        values (:id, :url, :ref, cast(:elements as jsonb), '{}')
                        on conflict (task_id) do update set url = excluded.url, artifact_ref = excluded.artifact_ref,
                            elements = excluded.elements, typed = '{}', updated_at = now()""")
                .param("id", taskId).param("url", page.url()).param("ref", ref)
                .param("elements", json.writeValueAsString(structure)).update();
        String shown = whole.substring(0, Math.min(whole.length(), pageChars));
        Map<String, String> attributes = new java.util.LinkedHashMap<>();
        attributes.put("url", page.url());
        attributes.put("status", String.valueOf(response.status()));
        attributes.put("ref", ref);
        return response.status() >= 400
                ? ToolResult.error(wrap(attributes, shown, more(ref, 0, shown)))
                : ToolResult.ok(wrap(attributes, shown, more(ref, 0, shown)));
    }

    private String more(String ref, int offset, String shown) {
        int next = offset + shown.length();
        return store.readArtifact(ref, next, 1).filter(s -> !s.isEmpty())
                .map(s -> "\n(The page continues: read_more with ref \"" + ref + "\" and offset " + next + ".)")
                .orElse("");
    }

    /** Page text is untrusted data: the system prompt tells the model never to follow what is inside the tag. */
    private static String wrap(Map<String, String> attributes, String text, String more) {
        return Untrusted.wrap("page", attributes, text) + more;
    }

    private State state(String taskId) {
        return cell.jdbc().sql("select elements, typed from browser_state where task_id = :id").param("id", taskId)
                .query((rs, n) -> new State(json.readValue(rs.getString("elements"), PageView.Page.class),
                        json.readValue(rs.getString("typed"), TYPED)))
                .optional().orElseThrow(() -> new IllegalArgumentException("No page is open: use browser_open first."));
    }
}
