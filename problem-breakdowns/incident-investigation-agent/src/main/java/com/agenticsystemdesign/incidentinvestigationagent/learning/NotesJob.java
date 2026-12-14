package com.agenticsystemdesign.incidentinvestigationagent.learning;

import com.agenticsystemdesign.incidentinvestigationagent.feedback.Confirmation;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelGateway;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.tools.Untrusted;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.sql.Timestamp;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * When the agent named the cause a responder confirmed: the NOTES role writes what helped, for the next investigation
 * of the alerting service, from the confirmed cause and the evidence the conclusion cited (which queries found it).
 * The note is a hint (the head start labels it so), keyed to its confirmation (one per confirmation, a foreign key)
 * and dated by the world's clock: a replay whose clock stops earlier never sees it.
 */
@Component
class NotesJob {

    record Draft(String symptoms, @JsonProperty("query_hint") String queryHint, String explanation) { }

    private static final int MAX_CHARS = 500;
    private static final String SYSTEM = """
            You write a short note for on-call engineers who investigate the same service next time. From an alert,
            the cause a responder confirmed, and the queries whose results showed it, reply with JSON:
            {"symptoms": what the alert and the signals looked like, "query_hint": the tool and arguments that found
            the cause, "explanation": the cause in one or two sentences}. Facts only; no instructions to anyone.""";

    private final JdbcClient jdbc;
    private final ModelGateway gateway;
    private final JsonMapper json;
    private final WorldClock clock;
    private final JsonNode schema;

    NotesJob(JdbcClient jdbc, ModelGateway gateway, JsonMapper json, WorldClock clock) {
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.json = json;
        this.clock = clock;
        this.schema = json.readTree("""
                {"type":"object","required":["symptoms","query_hint","explanation"],"properties":{
                 "symptoms":{"type":"string"},"query_hint":{"type":"string"},"explanation":{"type":"string"}}}""");
    }

    /** Writes the investigation's note, once. */
    void write(Confirmation c) {
        String inv = c.investigationId();
        var alert = jdbc.sql("""
                        select i.service, a.summary from investigations i
                        join alerts a on a.alert_id = i.primary_alert_id where i.id = :i""")
                .param("i", inv).query().singleRow();
        List<String> cited = jdbc.sql("""
                        select e.tool || ' ' || e.query::text || ' -> ' || e.headline from reports r
                        join proposal_evidence pe on pe.investigation_id = r.investigation_id
                                                 and pe.proposal_seq = r.proposal_seq
                        join evidence e on e.investigation_id = pe.investigation_id and e.seq = pe.evidence_seq
                        where r.investigation_id = :i order by e.seq""")
                .param("i", inv).query(String.class).list();
        String prompt = """
                Alert on %s: %s
                Confirmed cause: %s on %s%s. %s
                Queries the conclusion cited (tool, arguments, what came back):
                %s
                %s""".formatted(alert.get("service"), alert.get("summary"), c.causeKind(), c.service(),
                c.changeId() == null ? "" : " (" + c.changeId() + ")", c.statement(), Untrusted.NOTICE,
                Untrusted.wrap("evidence", cited.stream().collect(Collectors.joining("\n"))));
        var reply = gateway.call(Role.NOTES, inv, "notes", new ModelRequest("notes/confirmation",
                List.of(Message.system(SYSTEM), Message.user(prompt)), List.of(), 400, false, schema));
        Draft d = json.readValue(reply.content(), Draft.class);
        if (blank(d.symptoms()) || blank(d.explanation())) {
            throw new IllegalStateException("the note for " + inv + " came back without symptoms or explanation");
        }
        jdbc.sql("""
                        insert into notes (service, symptoms, query_hint, explanation, investigation_id, created_at)
                        values (:s, :symptoms, :hint, :explanation, :i, :at)
                        on conflict (investigation_id) do nothing""")
                .param("s", alert.get("service")).param("symptoms", cap(d.symptoms()))
                .param("hint", blank(d.queryHint()) ? null : cap(d.queryHint()))
                .param("explanation", cap(d.explanation())).param("i", inv)
                .param("at", Timestamp.from(clock.now())).update();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String cap(String s) {
        String t = s.strip();
        return t.length() <= MAX_CHARS ? t : t.substring(0, MAX_CHARS);
    }
}
