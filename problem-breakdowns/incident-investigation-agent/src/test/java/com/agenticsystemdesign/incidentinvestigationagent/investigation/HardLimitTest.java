package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static com.agenticsystemdesign.incidentinvestigationagent.investigation.Scripts.lastEvidence;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ScriptedModel;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * The hard limit: a durable timer cancels the work, closes the budget and reports from saved findings. The limit is
 * seconds here, with room for the two steps before the call that hangs; the update loop ticks every second, and
 * heartbeats are sent as they beat (so a cancelled model call learns it within a beat, not the SDK's 24 s throttle).
 *
 * <p>Why not time skipping: Temporal's test server never skips time while an activity is in flight (it holds a
 * time-skipping lock from schedule to completion), so a model call that hangs keeps a minutes-long timer from ever
 * firing early. Short real limits test the same workflow code.
 */
@TestPropertySource(properties = {"agent.limits.soft-time=8s", "agent.limits.hard-time=12s",
        "agent.notifications.update-interval=1s", "agent.notifications.heartbeat=2s",
        "agent.temporal.heartbeat-throttle=1s"})
class HardLimitTest extends IncidentTestSupport {

    private static final String OBSERVED = "C-311 cut checkout's payments client timeout from 2000 ms to 250 ms";

    @Test
    void atTheHardLimitTheInvestigationStopsAndReportsWithoutAnotherModelCall() throws Exception {
        model.on(Role.LEAD)
                .calls("get_recent_changes", "{\"service\":\"checkout-api\",\"from_min\":-60,\"to_min\":0}")
                .answers(r -> ScriptedModel.toolCalls(model.call("record_finding", """
                        {"statement":"%s","kind":"OBSERVED","evidence_ids":["%s"]}""".formatted(OBSERVED,
                        lastEvidence(r)))))
                .hangs(); // the third call never returns

        String inv = postAlert(startIncident("checkout-timeout"));
        await().atMost(Duration.ofSeconds(30)).until(() -> model.hanging() == 1
                || InvestigationStatus.INCOMPLETE.name().equals(statusOf(inv)));
        assertThat(model.hanging()).as("calls hanging when the limit comes (0: the steps before it were too slow)").isOne();
        long hungAt = System.nanoTime();
        awaitStatus(inv, InvestigationStatus.INCOMPLETE);
        assertThat(Duration.ofNanos(System.nanoTime() - hungAt)).isLessThan(Duration.ofSeconds(25));

        int calls = model.received().size();
        int rows = modelCalls(inv);

        // The hung call is interrupted (the cancellation reaches it with its next heartbeat: it beats every 5 s, and
        // this context sends each beat within a second) and charged; nothing after: the report needed no model.
        // Wait for the gateway to settle that row, not for the scripted call to return: the model's thread lets go
        // of the call (its finally block) before the gateway marks the reservation FAILED.
        await().atMost(Duration.ofSeconds(20)).until(() -> model.hanging() == 0 && jdbc.sql("""
                        select count(*) from model_calls where investigation_id = :i and outcome = 'RESERVED'""")
                .param("i", inv).query(Integer.class).single() == 0);
        assertThat(model.received()).hasSize(calls);
        assertThat(modelCalls(inv)).isEqualTo(rows);
        assertThat(model.received(Role.LEAD)).hasSize(3);
        assertThat(jdbc.sql("""
                        select call_key || ' ' || outcome from model_calls where investigation_id = :i and role = 'LEAD'
                        order by id""")
                .param("i", inv).query(String.class).list())
                .containsExactly("lead/step-1 OK", "lead/step-2 OK", "lead/step-3 FAILED");
        assertThat(jdbc.sql("select status = 'CLOSED' and model_calls = :n from budgets where investigation_id = :i")
                .param("i", inv).param("n", rows).query(Boolean.class).single()).isTrue();

        // The report is built from what was saved: the observed finding, labelled INCOMPLETE.
        String report = jdbc.sql("select label || ': ' || text from reports where investigation_id = :i")
                .param("i", inv).query(String.class).single();
        assertThat(report).startsWith("INCOMPLETE").contains("time limit", "Observed:\n- " + OBSERVED);

        // Responders were told along the way: the initial assessment first, updates beside the work, the report last.
        List<String> activities = client.fetchHistory(inv).getEvents().stream()
                .filter(e -> e.hasActivityTaskScheduledEventAttributes()
                        || e.hasActivityTaskCancelRequestedEventAttributes())
                .map(e -> e.hasActivityTaskCancelRequestedEventAttributes() ? "cancel"
                        : e.getActivityTaskScheduledEventAttributes().getActivityType().getName()).toList();
        assertThat(activities.indexOf("NotifyInitialAssessment")).isLessThan(activities.indexOf("InvestigationStep"));
        assertThat(activities).contains("NotifyMaybeUpdate", "NotifyHeartbeat");
        assertThat(activities.subList(activities.indexOf("InvestigationCloseBudget"), activities.size()))
                .containsSubsequence("InvestigationCloseBudget", "InvestigationReport", "NotifyFinalReport",
                        "InvestigationFinish");
        // The budget was closed before the hung step was cancelled: a gateway retry in between finds it CLOSED.
        assertThat(activities.indexOf("InvestigationCloseBudget")).isLessThan(activities.indexOf("cancel"));
    }

    private int modelCalls(String inv) {
        return jdbc.sql("select count(*) from model_calls where investigation_id = :i").param("i", inv)
                .query(Integer.class).single();
    }
}
