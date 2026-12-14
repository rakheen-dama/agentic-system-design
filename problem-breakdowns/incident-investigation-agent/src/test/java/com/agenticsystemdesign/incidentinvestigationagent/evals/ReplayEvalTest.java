package com.agenticsystemdesign.incidentinvestigationagent.evals;

import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.finishedRun;
import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.leadConcludes;
import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.startRun;
import static com.agenticsystemdesign.incidentinvestigationagent.evals.EvalScripts.verifierSays;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Role;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ReadTools;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolArguments.Args;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Replay evals: a case is a frozen snapshot at its cutoff; code grades the named cause against the expected one. */
class ReplayEvalTest extends IncidentTestSupport {

    @Autowired EvalCases cases;
    @Autowired Replays replays;
    @Autowired ReadTools tools;

    @Test
    void aReplayCannotSeeTheFixAndScoresPrecisionAndRecall() throws Exception {
        // The case realm is cut at T+10: the revert (C-312 at T+40), its commit and the postmortem don't exist there.
        EvalCase checkout = cases.find("checkout-timeout").orElseThrow();
        assertThat(checkout.status()).isEqualTo(EvalCase.Status.APPROVED);
        assertThat(checkout.expected()).isEqualTo(new ReplayGrader.Expected("CONFIG_CHANGE", "checkout-api", "C-311",
                false, "D-87"));
        replays.prepare(checkout);
        Instant alert = Replays.SEEDED_ALERT;
        assertThat(column("select change_id from world.changes where realm = :r", checkout.realm()))
                .contains("C-311", "D-87").doesNotContain("C-312");
        assertThat(column("select repo || '@' || sha from world.commits where realm = :r", checkout.realm()))
                .doesNotContain("commerce-backend@c7e5f20").noneMatch(c -> c.startsWith("postmortems@"));
        assertThat(jdbc.sql("select max(ts) from world.log_lines where realm = :r").param("r", checkout.realm())
                .query(java.sql.Timestamp.class).single().toInstant()).isBeforeOrEqualTo(alert.plusSeconds(600));
        assertThat(column("select realm from world.changes where realm = :r", "staging-checkout-timeout")).isEmpty();
        // Even a tool reading the case realm with a clock two hours on can't return what was never copied.
        var late = new ToolContext("inv-none", "test", AuthorKind.LEAD,
                new Realm(checkout.realm(), alert.plus(Duration.ofHours(2))), alert);
        String changes = tools.run(late, "get_recent_changes",
                Args.of(Map.of("service", "checkout-api", "from_min", -60, "to_min", 120))).shaped().body();
        assertThat(changes).contains("C-311").doesNotContain("C-312");

        // One version on two cases: the right cause on checkout-timeout (verified: LIKELY), the bait's neighbour on
        // payments-provider (an external PSP failure; the agent blames a checkout config change: SUSPECTED).
        leadConcludes(model, "checkout-api", "CONFIG_CHANGE", "checkout-api", "C-311");
        leadConcludes(model, "checkout-api", "CONFIG_CHANGE", "checkout-api", "C-418");
        verifierSays(model, "SUPPORTED");
        verifierSays(model, "UNRESOLVED");
        String runId = startRun(http(), """
                {"versions":["scripted+verifier"],"cases":["checkout-timeout","payments-provider"],"trials":1}""");
        JsonNode run = finishedRun(http(), runId);

        JsonNode trials = run.get("trials");
        assertThat(trials).hasSize(2);
        assertThat(trial(trials, 0)).containsExactly("checkout-timeout", "LIKELY", "CONFIG_CHANGE checkout-api C-311",
                "true", "false");
        assertThat(trial(trials, 1)).containsExactly("payments-provider", "SUSPECTED",
                "CONFIG_CHANGE checkout-api C-418", "false", "false");
        for (JsonNode t : trials) {
            assertThat(t.get("report_ms").asLong()).isNotNegative();
            assertThat(t.get("cost_usd").asDouble()).isPositive();     // shadow-priced model calls, every role
            assertThat(t.get("model_calls").asInt()).isGreaterThanOrEqualTo(3); // lead x2 + verifier
        }
        // The replay ran in the case realm, its clock stopped at the cutoff, on its own channel.
        String inv = trials.get(0).get("investigation_id").asString();
        assertThat(jdbc.sql("select realm, as_of, slack_channel from investigations where id = :i").param("i", inv)
                .query().singleRow()).containsEntry("realm", "case-checkout-timeout")
                .containsEntry("as_of", java.sql.Timestamp.from(alert.plusSeconds(600)))
                .containsEntry("slack_channel", "#eval-replays");
        assertThat(model.received(Role.LEAD)).allSatisfy(r -> assertThat(r.text()).doesNotContain("C-312"));

        // Precision over named causes 1/2, over LIKELY 1/1; recall 1/2; each with its Wilson interval.
        JsonNode summary = run.get("results").get(0).get("summary");
        assertRate(summary.get("precision"), 1, 2, 0.0945, 0.9055);
        assertRate(summary.get("precision_likely"), 1, 1, 0.2065, 1.0);
        assertRate(summary.get("recall"), 1, 2, 0.0945, 0.9055);
        assertThat(summary.get("abstention").get("n").asInt()).isZero(); // no case without a cause in this run
        assertThat(summary.get("median_report_ms").asLong()).isNotNegative();
        assertThat(summary.get("mean_cost_usd").asDouble()).isPositive();

        // The run is written down for the README: tables per version, the models behind it, the date.
        Path md = Path.of("build/evals", runId + ".md");
        assertThat(Path.of("build/evals", runId + ".json")).exists();
        assertThat(Files.readString(md)).contains("| scripted+verifier | 2 | 1/2 = 0.50 [0.09, 0.91] | 1/1 = 1.00",
                "lead=scripted/scripted", "| payments-provider | 1 |");
    }

    private java.util.List<String> column(String sql, String realm) {
        return jdbc.sql(sql).param("r", realm).query(String.class).list();
    }

    private static java.util.List<String> trial(JsonNode trials, int i) {
        JsonNode t = trials.get(i);
        return java.util.List.of(t.get("case_id").asString(), t.get("label").asString(), t.get("named").asString(),
                t.get("grade").get("correct").asString(), t.get("grade").get("partial").asString());
    }

    private static void assertRate(JsonNode rate, int k, int n, double low, double high) {
        assertThat(rate.get("k").asInt()).isEqualTo(k);
        assertThat(rate.get("n").asInt()).isEqualTo(n);
        assertThat(rate.get("low").asDouble()).isCloseTo(low, within(0.001));
        assertThat(rate.get("high").asDouble()).isCloseTo(high, within(0.001));
    }
}
