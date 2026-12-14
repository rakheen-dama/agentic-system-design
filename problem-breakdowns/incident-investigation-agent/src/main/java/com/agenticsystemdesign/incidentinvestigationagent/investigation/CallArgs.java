package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.evidence.Evidence;
import com.agenticsystemdesign.incidentinvestigationagent.evidence.EvidenceStore;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/**
 * A control tool's arguments, parsed and checked. Anything wrong throws {@link Invalid} with a message the model can
 * act on; the loop returns it as an INVALID result, which counts toward the repair limit.
 */
public final class CallArgs {

    /** The model's arguments don't fit the tool: say what to fix. */
    public static final class Invalid extends RuntimeException {

        public Invalid(String message) {
            super(message);
        }
    }

    private final JsonNode node;

    private CallArgs(JsonNode node) {
        this.node = node;
    }

    public static CallArgs of(ToolCall call) {
        return of(call.arguments());
    }

    static CallArgs of(String json) {
        return new CallArgs(ToolCall.parseObject(json)
                .orElseThrow(() -> new Invalid("the arguments must be a JSON object")));
    }

    /** The field's text, or null when it is missing or blank; an object or a list is INVALID, never coerced. */
    public String text(String field) {
        JsonNode v = node.path(field);
        if (v.isContainer()) {
            throw new Invalid("'" + field + "' must be a string, not " + (v.isArray() ? "a list" : "an object"));
        }
        return v.isMissingNode() || v.isNull() || v.asString().isBlank() ? null : v.asString().strip();
    }

    public String required(String field) {
        String v = text(field);
        if (v == null) {
            throw new Invalid("'" + field + "' is required");
        }
        return v;
    }

    /** A change id as the change history writes them ({@code C-311}, {@code D-88}, {@code F-17}), or null. */
    public String changeId(String field) {
        String v = text(field);
        if (v != null && !CHANGE_ID.matcher(v).matches()) {
            throw new Invalid("'" + field + "' must be a change id from get_recent_changes, such as \"C-311\"");
        }
        return v;
    }

    private static final java.util.regex.Pattern CHANGE_ID = java.util.regex.Pattern.compile("[A-Z]{1,3}-\\d{1,6}");

    public <E extends Enum<E>> E oneOf(String field, Class<E> type) {
        String v = required(field);
        try {
            return Enum.valueOf(type, v.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Invalid("'" + field + "' must be one of " + List.of(type.getEnumConstants()));
        }
    }

    /** A list field's strings; an object, or an object or list inside it, is INVALID. */
    public List<String> strings(String field) {
        JsonNode list = node.path(field);
        if (list.isObject()) {
            throw new Invalid("'" + field + "' must be a list of strings, not an object");
        }
        List<String> values = new ArrayList<>();
        for (JsonNode v : list) {
            if (v.isContainer()) {
                throw new Invalid("'" + field + "' must be a list of strings");
            }
            values.add(v.asString());
        }
        return values;
    }

    /**
     * {@code evidence_ids} as seqs, each this investigation's: a stranger is named back to the model here, before the
     * composite foreign key would refuse it.
     */
    public List<Integer> evidence(EvidenceStore store, String investigationId) {
        List<Integer> seqs = evidence();
        List<Integer> missing = store.missing(investigationId, seqs);
        if (!missing.isEmpty()) {
            throw new Invalid("this investigation has no evidence " + missing.stream().map(Evidence::ref).toList()
                    + "; cite ids from your tool results");
        }
        return seqs;
    }

    /** {@code evidence_ids} as seqs: each must be a quoted id such as {@code "ev-7"}. */
    private List<Integer> evidence() {
        List<Integer> seqs = new ArrayList<>();
        for (String ref : strings("evidence_ids")) {
            int seq = Evidence.parseRef(ref);
            if (seq < 1) {
                throw new Invalid("'" + ref + "' is not an evidence id; cite ids such as \"ev-7\" from tool results");
            }
            seqs.add(seq);
        }
        return seqs.stream().distinct().toList();
    }

    /** The elements of an array field, each as its own arguments. */
    public List<CallArgs> objects(String field) {
        List<CallArgs> items = new ArrayList<>();
        node.path(field).forEach(v -> items.add(new CallArgs(v)));
        return items;
    }

    public static ToolOutcome ok(ToolCall call, String content) {
        return ToolOutcome.of(call, ToolOutcome.Status.OK, content);
    }

    public static ToolOutcome invalid(ToolCall call, String message) {
        return ToolOutcome.of(call, ToolOutcome.Status.INVALID,
                "Invalid call: " + message + ". Fix the arguments and call again.");
    }

    public static ToolOutcome refused(ToolCall call, String message) {
        return ToolOutcome.of(call, ToolOutcome.Status.REFUSED, message);
    }
}
