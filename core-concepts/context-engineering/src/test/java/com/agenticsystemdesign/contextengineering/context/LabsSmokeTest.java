package com.agenticsystemdesign.contextengineering.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.contextengineering.SpringSmokeTest;
import com.agenticsystemdesign.contextengineering.agent.DecisionDemo;
import com.agenticsystemdesign.contextengineering.checks.ContextChecks;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Component 9 (cache lab), 7 (split calls) and 12 (the checks' cases are built right). */
class LabsSmokeTest extends SpringSmokeTest {

    @Autowired CacheLab cacheLab;
    @Autowired DecisionDemo decisions;
    @Autowired ContextChecks checks;

    @Test
    void appendingKeepsTheCachedPrefixRewritingAndTrimmingLoseIt() {
        budget.open("lab", null, null);
        var results = cacheLab.run("lab", List.of(CacheLab.Scenario.values()));
        int append = results.get(0).next().cachedTokens();
        int rewrite = results.get(1).next().cachedTokens();
        int trim = results.get(2).next().cachedTokens();
        assertThat(append).isGreaterThan(rewrite).isGreaterThan(trim);
        assertThat(results.get(2).next().inputTokens()).isLessThan(results.get(0).next().inputTokens());
        assertThat(results.get(2).next().inputCostUsd()).isGreaterThan(results.get(0).next().inputCostUsd());
    }

    @Test
    void splitCallsLetTheStoresCheckOverruleAWrongPolicyDecision() {
        budget.open("split", null, null);
        model.enqueueReply("{\"rule\":\"RET-1\",\"decision\":\"NOT_ELIGIBLE\",\"facts_used\":[\"41 days\"]}")
                .enqueueReply("Good news: you can return them.");
        var r = decisions.decide("split", "C-1042", "A2207", "They arrived broken.", true, DecisionDemo.Mode.SPLIT);
        assertThat(r.decision()).isEqualTo("ELIGIBLE");
        assertThat(r.clause()).isEqualTo("RET-2");
        assertThat(r.steps()).anySatisfy(step -> assertThat(step).contains("store's answer is used"));
        assertThat(r.modelCalls()).isEqualTo(2);
        assertThat(text(model.received().getFirst())).contains("closed 11 days ago");
    }

    /** PR review: the right decision under the wrong rule is overruled too (the writer gets the rule's text). */
    @Test
    void theRightDecisionUnderTheWrongRuleIsOverruled() {
        budget.open("rule", null, null);
        model.enqueueReply("{\"rule\":\"RET-1\",\"decision\":\"ELIGIBLE\",\"facts_used\":[]}").enqueueReply("Yes.");
        var r = decisions.decide("rule", "C-1042", "A2207", "They arrived broken.", true, DecisionDemo.Mode.SPLIT);
        assertThat(r.clause()).isEqualTo("RET-2");
        assertThat(text(model.lastRequest())).contains("RET-2");
    }

    @Test
    void theSingleCallSeesRawDatesAndNoComputedWindows() {
        budget.open("single", null, null);
        model.enqueueReply("{\"days_since_delivery\":39,\"window_days\":30,\"decision\":\"NOT_ELIGIBLE\","
                + "\"clause\":\"RET-1\",\"facts_used\":[],\"reply\":\"Sorry.\"}");
        var r = decisions.decide("single", "C-1042", "A2207", "They arrived broken.", true, DecisionDemo.Mode.SINGLE);
        assertThat(r.agreesWithStore()).isFalse();
        assertThat(text(model.received().getFirst())).contains("delivered on 2026-11-01", "Today is 2026-12-12")
                .doesNotContain("days left");
    }

    /** Review findings: the checks' sub-runs split what's left of the request's budget, and charge it back. */
    @Test
    void theChecksSpendComesOutOfTheRequestsBudget() {
        budget.open("checks", 0.06, null);
        model.respondWith(r -> com.agenticsystemdesign.contextengineering.gateway.ScriptedModel
                .reply("{\"decision\":\"ELIGIBLE\",\"rule\":\"RET-2\",\"reason\":\"r\"}"));
        checks.run("checks", 1);
        assertThat(budget.totals("checks").orElseThrow().costUsd()).isPositive();

        budget.open("spent", 0.001, null);
        budget.chargeFromSubRun("spent", 0.001);
        int before = model.received().size();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> checks.run("spent", 1))
                .isInstanceOf(com.agenticsystemdesign.contextengineering.budget.BudgetExceededException.class);
        assertThat(model.received()).hasSize(before);
    }

    @Test
    void everyCacheLabCallEndsOnACustomerTurn() {
        budget.open("lab2", null, null);
        cacheLab.run("lab2", List.of(CacheLab.Scenario.values()));
        assertThat(model.received()).allSatisfy(r -> assertThat(r.messages().getLast().role())
                .isEqualTo(com.agenticsystemdesign.contextengineering.gateway.Message.Role.USER));
    }

    @Test
    void theEvidenceSitsWhereEachPositionCaseSaysItDoes() {
        var cases = checks.cases();
        assertThat(cases).hasSize(6);
        String start = cases.get(0).context().get(1).content();
        String end = cases.get(2).context().get(1).content();
        assertThat(start.indexOf("Damage report")).isLessThan(start.length() / 5);
        assertThat(end.indexOf("Damage report")).isGreaterThan(end.length() * 4 / 5);
    }
}
