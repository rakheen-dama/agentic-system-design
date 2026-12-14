package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Helpers for scripted replies that depend on what the model was sent (evidence ids are numbered at run time). */
final class Scripts {

    private static final Pattern EVIDENCE = Pattern.compile("ev-(\\d+)");

    private Scripts() { }

    /** The first evidence id quoted in the last tool result of this request, e.g. {@code ev-3}. */
    static String lastEvidence(ModelRequest request) {
        Matcher m = EVIDENCE.matcher(lastToolResult(request));
        if (!m.find()) {
            throw new AssertionError("no evidence id in the last tool result: " + lastToolResult(request));
        }
        return m.group();
    }

    static String lastToolResult(ModelRequest request) {
        List<Message> messages = request.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i).kind() == Message.Kind.TOOL) {
                return messages.get(i).content();
            }
        }
        throw new AssertionError("no tool result in the request");
    }

    /** Everything the request's messages say, joined. */
    static String text(ModelRequest request) {
        return String.join("\n", request.messages().stream().map(Message::content).toList());
    }

    static String conclude(String kind, String service, String changeId, String statement, String... evidence) {
        return """
                {"cause_kind":"%s","service":"%s","change_id":"%s","statement":"%s","evidence_ids":[%s]}"""
                .formatted(kind, service, changeId, statement, quoted(evidence));
    }

    static String quoted(String... ids) {
        return String.join(",", java.util.Arrays.stream(ids).map(id -> "\"" + id + "\"").toList());
    }
}
