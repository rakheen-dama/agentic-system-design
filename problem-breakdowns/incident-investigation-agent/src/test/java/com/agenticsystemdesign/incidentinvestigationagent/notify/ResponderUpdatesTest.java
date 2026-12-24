package com.agenticsystemdesign.incidentinvestigationagent.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.incidentinvestigationagent.feedback.CauseConfirmed;
import com.agenticsystemdesign.incidentinvestigationagent.feedback.ReportRated;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelRequest;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationStatus;
import com.agenticsystemdesign.incidentinvestigationagent.slack.Slack;
import com.agenticsystemdesign.incidentinvestigationagent.slack.SlackMessage;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

/**
 * Responders' side: an assessment from facts before the agent has said anything, then a post only when the findings
 * changed and the summarizer judged them worth it, a heartbeat that costs no model call, and the report last, its
 * label line written by code. The update loop ticks every second here, the heartbeat after two quiet seconds, so on a
 * slow machine one may come before the finding too: the test asks only for one after it.
 */
@RecordApplicationEvents
@TestPropertySource(properties = {"agent.limits.soft-time=40s", "agent.limits.hard-time=60s",
        "agent.notifications.update-interval=1s", "agent.notifications.heartbeat=2s"})
class ResponderUpdatesTest extends IncidentTestSupport {

    private static final String OBSERVED = "C-311 cut checkout's payments client timeout from 2000 ms to 250 ms";
    private static final Pattern EVIDENCE = Pattern.compile("ev-\\d+");

    @Autowired Slack slack;
    @Autowired ApplicationEvents events;

    @Test
    void respondersGetAnEarlyAssessmentThenOnlyNewFindings() throws Exception {
        String alert = startIncident("checkout-timeout");
        String alertId = alert.replaceAll(".*\"alert_id\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        AtomicBoolean assessedBeforeTheAgentSpoke = new AtomicBoolean();
        AtomicReference<String> changes = new AtomicReference<>();
        AtomicInteger summarizerCallsAtHeartbeat = new AtomicInteger(-1);
        AtomicReference<String> summarizerSaw = new AtomicReference<>();

        model.on(Role.LEAD)
                .answers(r -> {
                    assessedBeforeTheAgentSpoke.set(posted(alertId, "INITIAL"));
                    return ScriptedModel.toolCalls(model.call("get_recent_changes",
                            "{\"service\":\"checkout-api\",\"from_min\":-60,\"to_min\":0}"));
                })
                .answers(r -> {
                    changes.set(lastEvidence(r));
                    return ScriptedModel.toolCalls(model.call("record_finding", """
                            {"statement":"%s","kind":"OBSERVED","evidence_ids":["%s"]}""".formatted(OBSERVED,
                            changes.get())));
                })
                .answers(r -> { // the agent works on quietly: one update for the finding, then a heartbeat
                    await().atMost(Duration.ofSeconds(15)).until(() -> heartbeatSinceTheFinding(alertId));
                    summarizerCallsAtHeartbeat.set(model.received(Role.SUMMARIZER).size());
                    return ScriptedModel.toolCalls(model.call("conclude", """
                            {"cause_kind":"CONFIG_CHANGE","service":"checkout-api","change_id":"C-311",\
                            "statement":"C-311's 250 ms timeout is below payments' p50.","evidence_ids":["%s"]}"""
                            .formatted(changes.get())));
                });
        model.on(Role.VERIFIER).answers(r -> ScriptedModel.toolCalls(model.call("give_verdict", """
                {"verdict":"UNRESOLVED","reason":"no payments latency evidence yet","evidence_ids":["%s"]}"""
                .formatted(changes.get()))));
        model.on(Role.SUMMARIZER)
                .answers(r -> {
                    summarizerSaw.set(text(r));
                    return answer("Observed: %s (\\\"%s\\\"). See also ev-999.".formatted(OBSERVED, changes.get()),
                            changes.get(), "ev-999");
                })
                .answers(r -> answer("Root cause confirmed: C-311 broke checkout.", changes.get()));

        String inv = postAlert(alert);
        awaitStatus(inv, InvestigationStatus.REPORTED);

        // Within the first minute, from facts alone: the assessment was posted before the lead's first reply came
        // back. It names the changes before the alert with their ids and times, and the dependencies to check.
        assertThat(assessedBeforeTheAgentSpoke).isTrue();
        List<Map<String, Object>> updates = jdbc.sql("""
                        select seq, kind, text, slack_ts from updates where investigation_id = :i order by seq""")
                .param("i", inv).query().listOfRows();
        assertThat(updates).allSatisfy(u -> assertThat(u.get("slack_ts")).isNotNull());
        List<Object> kinds = updates.stream().map(u -> u.get("kind")).toList();
        assertThat(kinds).filteredOn(kind -> !"HEARTBEAT".equals(kind)).containsExactly("INITIAL", "FINDING", "FINAL");
        assertThat(kinds).startsWith("INITIAL").endsWith("FINAL");
        List<Map<String, Object>> sinceTheFinding = updates.subList(kinds.indexOf("FINDING"), updates.size());
        assertThat(text(updates, "INITIAL")).contains("C-311 CONFIG on checkout-api at T-", "payments (CALLS)");

        // One findings change, one summarizer call, one post; quiet ticks asked nothing; the heartbeat cost no call.
        assertThat(summarizerCallsAtHeartbeat).hasValue(1);
        assertThat(model.received(Role.SUMMARIZER)).hasSize(2); // that update, and the report's prose
        assertThat(summarizerSaw.get()).contains("Observed:\n- " + OBSERVED, "*Investigating:*");
        assertThat(text(sinceTheFinding, "HEARTBEAT")).isEqualTo("Still investigating. Latest: " + OBSERVED + " [\""
                + changes.get() + "\"]");

        // The update cites only this investigation's evidence: ev-999 is gone from the text and the citations.
        String finding = text(updates, "FINDING");
        assertThat(finding).contains(changes.get()).doesNotContain("ev-999");
        assertThat(jdbc.sql("""
                        select 'ev-' || ue.evidence_seq from update_evidence ue join updates u
                          on u.investigation_id = ue.investigation_id and u.seq = ue.update_seq
                        where u.investigation_id = :i and u.kind = 'FINDING'""")
                .param("i", inv).query(String.class).list()).containsExactly(changes.get());

        // The report is last. Its label line is code's (the verdict was UNRESOLVED): the summarizer's "confirmed"
        // sits under it and changes nothing.
        String report = text(updates, "FINAL");
        assertThat(report.lines().findFirst()).hasValue(ReportLabel.SUSPECTED.line());
        assertThat(report).contains("Root cause confirmed", "*Where to look next:*");
        assertThat(jdbc.sql("select label from reports where investigation_id = :i").param("i", inv)
                .query(String.class).single()).isEqualTo("SUSPECTED");

        // In Slack: one thread, one message per update, each carrying its update id.
        Map<String, Object> thread = jdbc.sql("select slack_channel, slack_thread_ts from investigations where id = :i")
                .param("i", inv).query().singleRow();
        List<SlackMessage> messages = slack.replies((String) thread.get("slack_channel"),
                (String) thread.get("slack_thread_ts"));
        assertThat(messages).extracting(SlackMessage::ts).containsExactlyElementsOf(
                updates.stream().map(u -> (String) u.get("slack_ts")).toList());
        assertThat(messages).extracting(m -> m.metadata().get("event_payload")).containsExactlyElementsOf(
                updates.stream().map(u -> Map.of("update_id", inv + "/" + u.get("seq"))).toList());

        // Responders answer on the report: a rating, and the confirmed cause (once: the primary key). Each is a row
        // with its event published in the same transaction. Only the confirmation teaches (learning listens to
        // it: notes, eval cases); a rating is listed for a reviewer and never learned from.
        Object finalSeq = updates.getLast().get("seq");
        http().perform(post("/investigations/{i}/feedback", inv).contentType(MediaType.APPLICATION_JSON).content("""
                        {"rating":"HELPFUL","comment":"the timeout change was it","responder":"Priya","update_seq":%s}"""
                        .formatted(finalSeq)))
                .andExpect(status().isCreated());
        String confirmation = """
                {"cause_kind":"CONFIG_CHANGE","service":"checkout-api","change_id":"C-311",\
                "statement":"C-311 set the payments timeout below its p50; reverted at T+41.","confirmed_by":"Priya"}""";
        http().perform(post("/investigations/{i}/confirmation", inv).contentType(MediaType.APPLICATION_JSON)
                .content(confirmation)).andExpect(status().isCreated());
        http().perform(post("/investigations/{i}/confirmation", inv).contentType(MediaType.APPLICATION_JSON)
                .content(confirmation)).andExpect(status().isConflict());
        assertThat(events.stream(ReportRated.class)).extracting(ReportRated::investigationId).containsExactly(inv);
        assertThat(events.stream(CauseConfirmed.class)).containsExactly(new CauseConfirmed(inv));
    }

    private boolean posted(String alertId, String kind) {
        return jdbc.sql("""
                        select exists (select 1 from updates u join investigations i on i.id = u.investigation_id
                                       where i.primary_alert_id = :a and u.kind = :k and u.slack_ts is not null)""")
                .param("a", alertId).param("k", kind).query(Boolean.class).single();
    }

    private boolean heartbeatSinceTheFinding(String alertId) {
        return jdbc.sql("""
                        select exists (select 1 from updates f join updates h on h.investigation_id = f.investigation_id
                                         and h.seq > f.seq join investigations i on i.id = f.investigation_id
                                       where i.primary_alert_id = :a and f.kind = 'FINDING' and h.kind = 'HEARTBEAT'
                                         and h.slack_ts is not null)""")
                .param("a", alertId).query(Boolean.class).single();
    }

    private static String text(List<Map<String, Object>> updates, String kind) {
        return updates.stream().filter(u -> kind.equals(u.get("kind"))).map(u -> (String) u.get("text"))
                .findFirst().orElseThrow();
    }

    /** The summarizer's structured answer (message already JSON-escaped). */
    private static ModelResponse answer(String message, String... evidence) {
        return ScriptedModel.text("""
                {"should_post":true,"message":"%s","evidence_ids":[%s]}""".formatted(message,
                String.join(",", Arrays.stream(evidence).map(e -> "\"" + e + "\"").toList())));
    }

    private static String text(ModelRequest r) {
        return String.join("\n", r.messages().stream().map(Message::content).toList());
    }

    /** The first evidence id in the last tool result the lead was sent. */
    private static String lastEvidence(ModelRequest r) {
        Matcher m = EVIDENCE.matcher(r.messages().reversed().stream()
                .filter(msg -> msg.kind() == Message.Kind.TOOL).findFirst().orElseThrow().content());
        assertThat(m.find()).isTrue();
        return m.group();
    }
}
