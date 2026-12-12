package com.agenticsystemdesign.contextengineering.memory;

import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.CaseNote;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.ReturnAttempt;
import com.agenticsystemdesign.contextengineering.memory.SessionStore.Session;
import com.agenticsystemdesign.contextengineering.tokens.ContextOverflowException;
import com.agenticsystemdesign.contextengineering.tools.SupportTools;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the sparse memory a future session starts from: one short note per case, instead of the whole transcript.
 *
 * <p>Who writes what: code writes what the store's systems verified (which order, the last confirmed step: the
 * portal's answer, not anyone's description of it). The model writes only what needs reading the conversation:
 * the customer's goal and what is still open.
 *
 * <p>Not every session earns a note. One that tried a return or filed a damage report has something a future
 * agent would otherwise make the customer explain again; a question about delivery times doesn't.
 */
public class CaseNoteWriter {

    private final ModelGateway gateway;
    private final SessionStore sessions;
    private final CaseRecords records;
    private final JsonMapper json;
    private final JsonNode schema;

    public CaseNoteWriter(ModelGateway gateway, SessionStore sessions, CaseRecords records, JsonMapper json) {
        this.gateway = gateway;
        this.sessions = sessions;
        this.records = records;
        this.json = json;
        this.schema = json.readTree("""
                {"type":"object","properties":{"goal":{"type":"string"},"still_open":{"type":"string"}},
                 "required":["goal","still_open"]}""");
    }

    /** @return the note, or empty when the session had nothing worth carrying forward */
    public Optional<CaseNote> write(String runId, Session session, List<String> ordersDiscussed) {
        List<ReturnAttempt> attempts = records.attempts(session.customerId()).stream()
                .filter(a -> a.sessionId().equals(session.id())).toList();
        // Only what happened in this session counts: a report filed in another session earned that one its note.
        List<String> reported = records.reportedIn(session.id());
        String order = !attempts.isEmpty() ? attempts.getLast().orderId()
                : ordersDiscussed.stream().filter(reported::contains).findFirst().orElse(null);
        if (order == null) {
            return Optional.empty();
        }
        String verified = attempts.isEmpty()
                ? "Damage on arrival reported on the store's form: " + String.join("; ",
                records.damageReports(session.customerId(), order)) + ". No return attempted."
                : attempts.getLast().render();

        String transcript = SupportTools.transcript(sessions.turns(session.id(), 0));
        JsonNode fields;
        try {
            var response = gateway.complete(ModelRequest.of(runId, "case-note", List.of(
                    Message.system("You write case notes for a support team. Be brief: one sentence per field."),
                    Message.user("Conversation:\n" + transcript
                            + "\n\nWrite the customer's goal, and what is still open for the next agent.")
                            .withSection("transcript"))).withMaxOutputTokens(200).withSchema(schema));
            fields = parse(response.content());
        } catch (ContextOverflowException e) {
            // The whole transcript (compaction hides turns from the context, not from the store) can outgrow the
            // window. The verified fields don't need the model, so the note is still written.
            fields = json.createObjectNode()
                    .put("goal", "(not written: the conversation was too long for the note call; see " + session.id() + ")")
                    .put("still_open", "(not written; the last verified step above is from the store's records)");
        }
        CaseNote note = new CaseNote(0, session.customerId(), order, session.id(),
                text(fields, "goal", "(the model gave no goal)"), verified,
                text(fields, "still_open", "(the model gave nothing)"),
                "code (order, last verified step) + model (goal, still open)");
        return Optional.of(records.saveNote(note));
    }

    private JsonNode parse(String content) {
        try {
            return json.readTree(content);
        } catch (RuntimeException e) {
            return json.createObjectNode();
        }
    }

    private static String text(JsonNode fields, String name, String fallback) {
        String value = fields.path(name).asString("");
        return value.isBlank() ? fallback : value.trim();
    }
}
