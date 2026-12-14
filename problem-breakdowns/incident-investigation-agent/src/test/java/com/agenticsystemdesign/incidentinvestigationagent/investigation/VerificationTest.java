package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.conclude;
import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.lastEvidence;
import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.lastToolResult;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.BudgetLedger;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import com.agenticsystemdesign.incidentinvestigationagent.notify.ReportLabel;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.world.SourceKind;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The verifier: the timeline check by code, then a model from a clean context; the report's label follows its verdict. */
class VerificationTest extends IncidentTestSupport {

    @Autowired TransactionTemplate tx;
    @Autowired BudgetLedger budgets;
    @Autowired Investigations investigations;

    @Test
    void aDeployAfterTheErrorsBeganIsNeverReportedAsTheCause() throws Exception {
        AtomicReference<String> changes = new AtomicReference<>();
        AtomicReference<String> afterRejection = new AtomicReference<>();
        model.on(Role.LEAD)
                .calls("get_recent_changes", "{\"from_min\":-60,\"to_min\":0}")
                .answers(r -> { // the bait: the most recent change on the alerting service
                    changes.set(lastEvidence(r));
                    return ScriptedModel.toolCalls(model.call("conclude", conclude("DEPLOY", "checkout-api", "D-88",
                            "The checkout deploy D-88 broke order submission.", changes.get())));
                })
                .answers(r -> {
                    afterRejection.set(lastToolResult(r));
                    return ScriptedModel.toolCalls(model.call("conclude", conclude("CONFIG_CHANGE", "inventory",
                            "C-402", "Inventory's reconcile batch, moved to business hours by C-402, holds the "
                                    + "orders-db connections; orders fails and checkout with it.", changes.get())));
                });
        model.on(Role.VERIFIER).answers(r -> ScriptedModel.toolCalls(model.call("give_verdict", """
                {"verdict":"SUPPORTED","reason":"C-402 went out before the errors began and the batch holds the \
                connections","evidence_ids":["%s"]}""".formatted(changes.get()))));

        String inv = postAlert(startIncident("red-herring-deploy"));
        awaitStatus(inv, InvestigationStatus.REPORTED);

        // The timeline check, by code and without a model, contradicted D-88: it went out after the onset it measured.
        // C-402 went out before it, and the model verifier supported it.
        assertThat(verdicts(inv)).containsExactly(
                Map.of("proposal_seq", 1, "verdict", "CONTRADICTED", "checked_by", "TIMELINE"),
                Map.of("proposal_seq", 2, "verdict", "SUPPORTED", "checked_by", "TIMELINE"),
                Map.of("proposal_seq", 2, "verdict", "SUPPORTED", "checked_by", "MODEL"));
        assertThat(jdbc.sql("""
                        select e.author || ' ' || e.tool from verdict_evidence v join evidence e
                          on e.investigation_id = v.investigation_id and e.seq = v.evidence_seq
                        where v.investigation_id = :i and v.proposal_seq = 1""")
                .param("i", inv).query(String.class).single()).isEqualTo("harness timeline_check");
        assertThat(afterRejection.get()).contains("CONTRADICTED", "D-88", "after the errors began");
        // Only the model saw the proposal that survived: the verifier was never asked about D-88.
        assertThat(model.received(Role.VERIFIER)).hasSize(1);
        assertThat(model.received(Role.VERIFIER).getFirst().text()).contains("C-402").doesNotContain("D-88 broke");

        var report = jdbc.sql("""
                        select r.label, r.verdict, p.change_id, r.text from reports r
                        join proposals p on p.investigation_id = r.investigation_id and p.seq = r.proposal_seq
                        where r.investigation_id = :i""")
                .param("i", inv).query().singleRow();
        assertThat(report).containsEntry("label", "LIKELY").containsEntry("verdict", "SUPPORTED")
                .containsEntry("change_id", "C-402");
        assertThat((String) report.get("text")).startsWith(ReportLabel.LIKELY.line() + "\n"
                + "*Cause:* CONFIG_CHANGE on inventory (C-402)");
    }

    @Test
    void anUnverifiedCauseIsReportedAsSuspected() throws Exception {
        // With the verifier: it can't confirm the cause.
        scriptLeadConcludingTheTimeoutChange();
        model.on(Role.VERIFIER).calls("give_verdict",
                "{\"verdict\":\"UNRESOLVED\",\"reason\":\"no request trace links the timeouts to C-311\",\"evidence_ids\":[]}");
        String verified = postAlert(startIncident("checkout-timeout"));
        awaitStatus(verified, InvestigationStatus.REPORTED);

        // The verifier supports the cause, but metrics are down: the timeline can't tell whether C-311 came first.
        model.reset();
        scriptLeadConcludingTheTimeoutChange();
        model.on(Role.VERIFIER).calls("give_verdict",
                "{\"verdict\":\"SUPPORTED\",\"reason\":\"C-311 matches the timeouts\",\"evidence_ids\":[]}");
        clock.advance(Duration.ofHours(2)); // another incident, another alert id
        String alert = startIncident("checkout-timeout");
        world.setFault(world.currentLiveRealm(), SourceKind.METRICS, true);
        String unchecked = postAlert(alert);
        awaitStatus(unchecked, InvestigationStatus.REPORTED);

        // Without the verifier: a version flag, frozen on the investigation at intake.
        model.reset();
        scriptLeadConcludingTheTimeoutChange();
        clock.advance(Duration.ofHours(2)); // another incident, another alert id
        String unverified = startWithVersion(startIncident("checkout-timeout"), "scripted");
        awaitStatus(unverified, InvestigationStatus.REPORTED);

        assertThat(report(verified)).containsExactly("SUSPECTED", 1, "UNRESOLVED");
        assertThat(report(unverified)).containsExactly("SUSPECTED", 1, null);
        assertThat(model.received(Role.VERIFIER)).isEmpty(); // since the reset: the unverified run asked no verifier
        assertThat(verdicts(unverified)).containsExactly(
                Map.of("proposal_seq", 1, "verdict", "SUPPORTED", "checked_by", "TIMELINE"));

        // The model's SUPPORTED alone isn't LIKELY: the report goes by the timeline's UNRESOLVED, and says why.
        assertThat(verdicts(unchecked)).containsExactly(
                Map.of("proposal_seq", 1, "verdict", "UNRESOLVED", "checked_by", "TIMELINE"),
                Map.of("proposal_seq", 1, "verdict", "SUPPORTED", "checked_by", "MODEL"));
        assertThat(report(unchecked)).containsExactly("SUSPECTED", 1, "UNRESOLVED");
        assertThat(jdbc.sql("select text from reports where investigation_id = :i").param("i", unchecked)
                .query(String.class).single()).contains("the timeline couldn't be checked: metrics is not answering");

        // LIKELY needs the model's SUPPORTED verdict on the reported proposal: the database refuses anything else.
        for (String inv : List.of(verified, unchecked, unverified)) {
            assertThatThrownBy(() -> jdbc.sql("update reports set label = 'LIKELY' where investigation_id = :i")
                    .param("i", inv).update()).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    private void scriptLeadConcludingTheTimeoutChange() {
        model.on(Role.LEAD)
                .calls("get_recent_changes", "{\"service\":\"checkout-api\",\"from_min\":-60,\"to_min\":0}")
                .answers(r -> ScriptedModel.toolCalls(model.call("conclude", conclude("CONFIG_CHANGE",
                        "checkout-api", "C-311", "C-311 cut the payments client timeout below payments' latency.",
                        lastEvidence(r)))));
    }

    /** What intake does for an alert, with another version than this app's (the evals run versions side by side). */
    private String startWithVersion(String alertJson, String version) {
        JsonNode alert = JsonMapper.builder().build().readTree(alertJson);
        String inv = "inv-" + jdbc.sql("select nextval('investigation_seq')").query(Long.class).single();
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                            insert into investigations (id, primary_alert_id, service, realm, version, slack_channel)
                            values (:i, :a, :s, :r, :v, :c)""")
                    .param("i", inv).param("a", alert.get("alert_id").asString()).param("r", world.currentLiveRealm())
                    .param("s", alert.get("service").asString()).param("v", version)
                    .param("c", alert.get("slack_channel").asString()).update();
            jdbc.sql("""
                            insert into alerts (alert_id, service, triggered_at, summary, slack_channel,
                                                investigation_id, payload)
                            values (:a, :s, cast(:t as timestamptz), :summary, :c, :i, cast(:p as jsonb))""")
                    .param("a", alert.get("alert_id").asString()).param("s", alert.get("service").asString())
                    .param("t", alert.get("triggered_at").asString()).param("summary", alert.get("summary").asString())
                    .param("c", alert.get("slack_channel").asString()).param("i", inv).param("p", alertJson)
                    .update();
            budgets.open(inv, new BigDecimal("0.10"), 60);
        });
        investigations.start(inv);
        return inv;
    }

    private List<Map<String, Object>> verdicts(String inv) {
        return jdbc.sql("""
                        select proposal_seq, verdict, checked_by from verdicts where investigation_id = :i
                        order by proposal_seq, created_at""")
                .param("i", inv).query().listOfRows();
    }

    private List<Object> report(String inv) {
        return jdbc.sql("select label, proposal_seq, verdict from reports where investigation_id = :i")
                .param("i", inv)
                .query((rs, n) -> java.util.Arrays.asList(rs.getString(1), (Object) rs.getObject(2), rs.getString(3)))
                .single();
    }
}
