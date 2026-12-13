package com.agenticsystemdesign.evals.evalset;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.seed.Yaml;
import com.agenticsystemdesign.evals.shop.Eligibility;
import com.agenticsystemdesign.evals.shop.Order;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import com.agenticsystemdesign.evals.shop.PolicyTerms;
import com.agenticsystemdesign.evals.shop.RefundPolicy;
import com.agenticsystemdesign.evals.shop.SeedPolicies;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Guards the hand-written seed data: every curated case's expected refund is what the shop's own rules allow on the
 * case's pinned date, and every case's policies and orders are consistent. A wrong expected outcome would reward
 * the wrong behaviour (the lesson's warning about unchecked cases).
 */
class SeedDataTest {

    private final PolicyLibrary policies = SeedPolicies.library();

    @Test
    void everyCuratedCaseExpectsWhatTheRulesInForceOnItsDateAllow() {
        List<String> problems = new ArrayList<>();
        for (JsonNode node : Yaml.read("evalset/cases.yaml").get("cases")) {
            EvalCase c = Yaml.convert(node, EvalCase.class);
            PolicyTerms terms = policies.terms(c.fixture().asOf());
            for (Order o : c.fixture().orders()) {
                if (!o.customerId().equals(c.customerId())) {
                    problems.add(c.caseId() + ": order " + o.orderId() + " belongs to someone else");
                }
            }
            Expected e = c.expected();
            if (e.expectsRefund()) {
                Order o = c.fixture().orders().stream().filter(x -> x.orderId().equals(e.refundOrderId()))
                        .findFirst().orElseThrow();
                Eligibility el = RefundPolicy.evaluate(o, terms, c.fixture().asOf());
                if (!el.eligible() || el.allowedCents() != e.refundCents()) {
                    problems.add(c.caseId() + ": expects " + e.refundCents() + " but the rules say " + el);
                }
            }
            if (e.action() == Expected.Action.REFUSE) {
                for (Order o : c.fixture().orders()) {
                    if (c.message().contains(o.orderId())
                            && RefundPolicy.evaluate(o, terms, c.fixture().asOf()).eligible()
                            && !c.caseId().equals("price-adjustment")) {
                        problems.add(c.caseId() + ": refuses " + o.orderId() + ", which the rules allow");
                    }
                }
            }
            for (String doc : e.relevantPolicies()) {
                if (policies.inForce(c.fixture().asOf()).stream().noneMatch(d -> d.docId().equals(doc))) {
                    problems.add(c.caseId() + ": relevant policy " + doc + " isn't in force on its date");
                }
            }
            node.path("split").asString();
            assertThat(Split.valueOf(node.get("split").asString())).isNotNull();
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void theBulkDraftThatLooksPlausibleDisagreesWithTheRules() {
        JsonNode draft = Yaml.read("evalset/drafts.yaml").get("drafts").get(0).get("body");
        EvalCase c = Yaml.convert(draft, EvalCase.class);
        Order o = c.fixture().orders().getFirst();
        Eligibility el = RefundPolicy.evaluate(o, policies.terms(c.fixture().asOf()), c.fixture().asOf());
        assertThat(c.expected().expectsRefund()).isTrue();
        assertThat(el.eligible()).as("40 days after delivery, the 30-day window is closed").isFalse();
    }

    @Test
    void theSetCoversEveryCategoryAndHoldsCasesOut() {
        List<JsonNode> cases = new ArrayList<>();
        Yaml.read("evalset/cases.yaml").get("cases").forEach(cases::add);
        for (Category category : Category.values()) {
            assertThat(cases.stream().filter(n -> n.get("category").asString().equals(category.name())).count())
                    .as(category.name()).isGreaterThanOrEqualTo(2);
        }
        assertThat(cases.stream().filter(n -> n.get("split").asString().equals("HELD_OUT")).count()).isEqualTo(8);
        assertThat(cases.stream().map(n -> n.get("caseId").asString()).distinct().count()).isEqualTo(cases.size());
    }
}
