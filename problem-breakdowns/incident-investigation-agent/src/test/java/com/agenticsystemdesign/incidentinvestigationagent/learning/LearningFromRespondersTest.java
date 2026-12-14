package com.agenticsystemdesign.incidentinvestigationagent.learning;

import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.finishedRun;
import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.leadConcludes;
import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.startRun;
import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.text;
import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.verifierSays;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCase;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCases;
import com.agenticsystemdesign.incidentinvestigationagent.feedback.CauseConfirmed;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationStatus;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Learning from responders: only a confirmed cause teaches, a miss as a reviewed eval case, a hit as a note. */
class LearningFromRespondersTest extends IncidentTestSupport {

    static final String HINT = "get_recent_changes service=checkout-api from_min=-60 shows C-311 cutting the timeout";

    @Autowired EvalCases cases;
    @Autowired TransactionTemplate tx;
    @Autowired ApplicationEventPublisher events;

    @Test
    void aConfirmedMissBecomesACaseAndAHelpfulQueryANote() throws Exception {
        // 1. The agent blames inventory's deploy D-87 (the bait); responders confirm the timeout change C-311.
        leadConcludes(model, null, "DEPLOY", "inventory", "D-87");
        verifierSays(model, "UNRESOLVED");
        String missed = postAlert(startIncident("checkout-timeout"));
        Instant missedAlert = now();
        awaitStatus(missed, InvestigationStatus.REPORTED);
        world.resolveIncident(Realm.LIVE, "checkout-timeout"); // the revert lands at T+40, in the live world
        confirm(missed, "CONFIG_CHANGE", "checkout-api", "C-311");

        // ... becomes a CANDIDATE case: the preserved window (the live world up to alert + 10 min), the confirmed
        // cause expected, the agent's wrong change as the bait.
        String caseId = "fb-" + missed;
        await().atMost(Duration.ofSeconds(30)).until(() -> cases.find(caseId).isPresent());
        EvalCase candidate = cases.find(caseId).orElseThrow();
        assertThat(candidate).extracting(EvalCase::status, EvalCase::origin, EvalCase::expectedChangeId,
                        EvalCase::baitChangeId, EvalCase::sourceInvestigation, EvalCase::scenario)
                .containsExactly(EvalCase.Status.CANDIDATE, EvalCase.Origin.FEEDBACK, "C-311", "D-87", missed,
                        "checkout-timeout");
        assertThat(jdbc.sql("select change_id from world.changes where realm = :r").param("r", candidate.realm())
                .query(String.class).list()).contains("C-311").doesNotContain("C-312");
        assertThat(jdbc.sql("select count(*) from notes where investigation_id = :i").param("i", missed)
                .query(Integer.class).single()).isZero(); // a miss teaches no note

        // A run ignores a CANDIDATE: a responder's word isn't a reviewed case yet.
        String ignored = startRun(http(), "{\"versions\":[\"scripted\"],\"cases\":[\"%s\"]}".formatted(caseId));
        assertThat(finishedRun(http(), ignored).get("trials")).isEmpty();

        // 2. The agent gets it, verified; the confirmation starts the notes job (NOTES role, from the cited query).
        clock.advance(Duration.ofHours(1));
        leadConcludes(model, "checkout-api", "CONFIG_CHANGE", "checkout-api", "C-311");
        verifierSays(model, "SUPPORTED");
        model.on(Role.NOTES).says("""
                {"symptoms":"checkout-api 5xx ratio near 38%% on POST /api/checkout/submit; payments looks healthy",\
                "query_hint":"%s","explanation":"A config change cut the payments client timeout below payments' \
                p50 latency."}""".formatted(HINT));
        String hit = postAlert(startIncident("checkout-timeout"));
        awaitStatus(hit, InvestigationStatus.REPORTED);
        confirm(hit, "CONFIG_CHANGE", "checkout-api", "C-311");
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("select count(*) from notes where "
                + "investigation_id = :i").param("i", hit).query(Integer.class).single() == 1);
        Map<String, Object> note = jdbc.sql(
                        "select service, query_hint, created_at from notes where investigation_id = :i")
                .param("i", hit).query().singleRow();
        assertThat(note).containsEntry("service", "checkout-api").containsEntry("query_hint", HINT)
                .containsEntry("created_at", Timestamp.from(now())); // the world's clock
        String notesPrompt = text(model.received(Role.NOTES).getFirst().request());
        assertThat(notesPrompt).contains("CONFIG_CHANGE on checkout-api (C-311)", "get_recent_changes");
        assertThat(cases.find("fb-" + hit)).isEmpty(); // a hit makes no case

        // 3. A later checkout incident: the head start shows the note as a hint.
        clock.advance(Duration.ofHours(1));
        model.reset();
        String later = postAlert(startIncident("checkout-timeout"));
        awaitStatus(later, InvestigationStatus.REPORTED);
        assertThat(model.received(Role.LEAD).getFirst().text()).contains(HINT);

        // 4. A reviewer approves the case (once); now a run replays it, and its clock stops before the note existed.
        model.reset();
        assertThat(approve(caseId)).isEqualTo(200);
        assertThat(approve(caseId)).isEqualTo(409);
        leadConcludes(model, "checkout-api", "CONFIG_CHANGE", "checkout-api", "C-311");
        JsonNode run = finishedRun(http(), startRun(http(),
                "{\"versions\":[\"scripted\"],\"cases\":[\"%s\"]}".formatted(caseId)));
        JsonNode trial = run.get("trials").get(0);
        assertThat(trial.get("label").asString()).isEqualTo("SUSPECTED"); // no verifier in this version
        assertThat(trial.get("grade").get("correct").asBoolean()).isTrue();
        assertThat(jdbc.sql("select as_of from investigations where id = :i")
                .param("i", trial.get("investigation_id").asString()).query(Timestamp.class).single().toInstant())
                .isEqualTo(missedAlert.plus(Duration.ofMinutes(10)));
        assertThat(model.received(Role.LEAD).getFirst().text()).doesNotContain(HINT);
    }

    /** What WP-C's confirm endpoint does: the confirmation, and the event after it commits. */
    private void confirm(String inv, String kind, String service, String changeId) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                            insert into confirmations (investigation_id, cause_kind, service, change_id, statement,
                                                       confirmed_by)
                            values (:i, :k, :s, :c, 'confirmed in the postmortem', 'priya')""")
                    .param("i", inv).param("k", kind).param("s", service).param("c", changeId).update();
            events.publishEvent(new CauseConfirmed(inv));
        });
    }

    private int approve(String caseId) throws Exception {
        return http().perform(MockMvcRequestBuilders.post("/evals/cases/{id}/approve", caseId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reviewer\":\"lee\"}")).andReturn()
                .getResponse().getStatus();
    }
}
