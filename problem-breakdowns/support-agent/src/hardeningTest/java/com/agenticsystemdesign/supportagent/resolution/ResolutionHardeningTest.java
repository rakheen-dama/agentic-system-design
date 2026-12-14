package com.agenticsystemdesign.supportagent.resolution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.supportagent.AgentProperties.CommerceSettings.Endpoint;
import com.agenticsystemdesign.supportagent.judge.JudgeVerdict.Verdict;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Regression guards for the Resolution Service's edges: not the lesson's path, but each a guarantee it claims. */
class ResolutionHardeningTest extends ResolutionTestSupport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void twoChatsCannotEachHaveARefundOpenForTheSameItem() {
        TestCustomer customer = newCustomer();
        String first = openCase(customer);
        String second = openCase(customer);
        String order = customer.order("O-1001");
        String item = customer.item("I-1001-1");
        ActionView a = check(first, customer, order, item, Reason.DAMAGED_ON_ARRIVAL);
        ActionView b = check(second, customer, order, item, Reason.DAMAGED_ON_ARRIVAL);
        resolution.requestIssue(first, customer.id(), a.actionId());
        assertThatThrownBy(() -> resolution.requestIssue(second, customer.id(), b.actionId()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("a refund for this item is already in progress");
        assertThat(resolution.view(b.actionId()).status()).isEqualTo(ActionStatus.CHECKED);
    }

    @Test
    void onTheLegacyEndpointASendWhoseResultWasNeverRecordedGoesToReviewWithoutResending() {
        TestCustomer customer = newCustomer();
        String caseId = openCase(customer);
        String item = customer.item("I-1001-1");
        ActionView confirmed = checkedIssuedAndConfirmed(caseId, customer, customer.order("O-1001"), item,
                Reason.DAMAGED_ON_ARRIVAL);
        faults.useEndpoint(Endpoint.LEGACY);
        // A worker sent it and died before recording the answer: sent_at is set, no operation id.
        jdbc.sql("update actions set sent_at = now() where action_id = :id").param("id", confirmed.actionId()).update();
        assertThat(resolution.submit(confirmed.actionId()).status()).isEqualTo(ActionStatus.REVIEW);
        assertThat(commerceRefunds(item).count()).isZero();
    }

    @Test
    void aRefundCommerceRefusesFailsAndGivesItsExposureBack() {
        TestCustomer customer = newCustomer();
        String caseId = openCase(customer);
        String item = customer.item("I-1001-1");
        ActionView confirmed = checkedIssuedAndConfirmed(caseId, customer, customer.order("O-1001"), item,
                Reason.DAMAGED_ON_ARRIVAL);
        String period = YearMonth.now(ZoneOffset.UTC).toString();
        assertThat(used(customer, period)).isEqualByComparingTo("49.99");
        // Refunded through another channel meanwhile: commerce has nothing left to refund.
        jdbc.sql("update commerce.order_lines set refunded_usd = paid_usd where item_id = :i").param("i", item).update();

        ActionView failed = resolution.submit(confirmed.actionId());
        assertThat(failed.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(failed.detail()).contains("nothing left to refund");
        assertThat(used(customer, period)).isEqualByComparingTo("0");
        assertThat(resolution.submit(confirmed.actionId()).status()).isEqualTo(ActionStatus.FAILED);
        assertThat(used(customer, period)).isEqualByComparingTo("0"); // released once
    }

    @Test
    void aConfirmedRefundHeldForARepGivesItsExposureBackAndMovesOnlyOnApproval() {
        TestCustomer customer = newCustomer();
        String caseId = openCase(customer);
        String item = customer.item("I-1001-1");
        ActionView confirmed = checkedIssuedAndConfirmed(caseId, customer, customer.order("O-1001"), item,
                Reason.DAMAGED_ON_ARRIVAL);
        String period = YearMonth.now(ZoneOffset.UTC).toString();
        assertThat(used(customer, period)).isEqualByComparingTo("49.99");

        // A rep took the case before the worker sent it: the refund now waits for them, and its reservation is back.
        assertThat(resolution.holdForPerson(confirmed.actionId()).status()).isEqualTo(ActionStatus.AWAITING_REP_APPROVAL);
        assertThat(used(customer, period)).isEqualByComparingTo("0");
        assertThat(resolution.holdForPerson(confirmed.actionId()).status()).isEqualTo(ActionStatus.AWAITING_REP_APPROVAL);
        assertThat(commerceRefunds(item).count()).isZero();

        assertThat(resolution.repDecide(caseId, "rep-sam", confirmed.actionId(), true, "ok").status())
                .isEqualTo(ActionStatus.SUBMITTING);
        assertThat(resolution.submit(confirmed.actionId()).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(commerceRefunds(item).count()).isEqualTo(1);
        // Already sent: a late hold leaves it alone.
        assertThat(resolution.holdForPerson(confirmed.actionId()).status()).isEqualTo(ActionStatus.SUCCEEDED);
    }

    @Test
    void anUnconfirmedCardExpiresAndStopsHoldingTheItem() {
        TestCustomer customer = newCustomer();
        String first = openCase(customer);
        String order = customer.order("O-1001");
        String item = customer.item("I-1001-1");
        ActionView card = resolution.requestIssue(first, customer.id(),
                check(first, customer, order, item, Reason.DAMAGED_ON_ARRIVAL).actionId());
        jdbc.sql("update actions set expires_at = now() - interval '1 minute' where action_id = :id")
                .param("id", card.actionId()).update();

        // A confirmation after the check expired is refused and the card expires: nothing moves on old terms.
        assertThatThrownBy(() -> resolution.confirm(first, customer.id(), card.actionId(), card.bindingHash()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expired");
        assertThat(resolution.view(card.actionId()).status()).isEqualTo(ActionStatus.EXPIRED);

        // An abandoned card in one chat doesn't block the item for the next chat.
        String abandoned = resolution.requestIssue(first, customer.id(),
                check(first, customer, order, item, Reason.DAMAGED_ON_ARRIVAL).actionId()).actionId();
        jdbc.sql("update actions set expires_at = now() - interval '1 minute' where action_id = :id")
                .param("id", abandoned).update();
        String second = openCase(customer);
        ActionView fresh = resolution.requestIssue(second, customer.id(),
                check(second, customer, order, item, Reason.DAMAGED_ON_ARRIVAL).actionId());
        assertThat(fresh.status()).isEqualTo(ActionStatus.AWAITING_CONFIRMATION);
        assertThat(resolution.view(abandoned).status()).isEqualTo(ActionStatus.EXPIRED);
        assertThat(commerceRefunds(item).count()).isZero();
    }

    @Test
    void aSubmissionTheHarnessGaveUpOnGoesToReviewAndKeepsItsReservation() {
        TestCustomer customer = newCustomer();
        String caseId = openCase(customer);
        ActionView confirmed = checkedIssuedAndConfirmed(caseId, customer, customer.order("O-1001"),
                customer.item("I-1001-1"), Reason.DAMAGED_ON_ARRIVAL);
        String period = YearMonth.now(ZoneOffset.UTC).toString();
        ActionView review = resolution.markForReview(confirmed.actionId(), "submission didn't complete");
        assertThat(review.status()).isEqualTo(ActionStatus.REVIEW);
        assertThat(used(customer, period)).isEqualByComparingTo("49.99"); // money may have moved: still counted
        assertThat(resolution.submit(confirmed.actionId()).status()).isEqualTo(ActionStatus.REVIEW); // nothing resent
    }

    @Test
    void anExpiredCheckCannotBeIssued() {
        TestCustomer customer = newCustomer();
        String caseId = openCase(customer);
        ActionView check = check(caseId, customer, customer.order("O-1001"), customer.item("I-1001-1"),
                Reason.DAMAGED_ON_ARRIVAL);
        jdbc.sql("update actions set expires_at = now() - interval '1 minute' where action_id = :id")
                .param("id", check.actionId()).update();
        assertThatThrownBy(() -> resolution.requestIssue(caseId, customer.id(), check.actionId()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("the check expired; check again");
        assertThat(resolution.view(check.actionId()).status()).isEqualTo(ActionStatus.EXPIRED);
    }

    @Test
    void aJudgeThatCannotBePaidForSendsTheClaimToAPerson() {
        TestCustomer customer = newCustomer();
        String caseId = openCase(customer); // no budget opened: the judge's call can't be reserved
        jdbc.sql("insert into evidence (evidence_id, case_id, customer_id, order_id, item_id, text) "
                        + "values (:id, :case, :c, :o, :i, 'Plastic body.')")
                .param("id", "E-" + customer.suffix()).param("case", caseId).param("c", customer.id())
                .param("o", customer.order("O-1002")).param("i", customer.item("I-1002-3")).update();
        ActionView check = check(caseId, customer, customer.order("O-1002"), customer.item("I-1002-3"),
                Reason.NOT_AS_DESCRIBED);
        assertThat(check.decision()).isEqualTo(Decision.NEEDS_PERSON);
        assertThat(check.judgeReviewId()).isNotNull();
    }

    @Test
    void refundRulesCoverTheOutcomesTheWorldDoesNotReach() {
        var facts = new RefundRules.Facts(new BigDecimal("30.00"), LocalDate.now().minusDays(2), LocalDate.now());
        var damaged = JSON.readTree("""
                {"reason": "DAMAGED_ON_ARRIVAL", "report_within_days": 7, "refund_without_return_max_usd": 20,
                 "over_max": "RETURN_REQUIRED"}""");
        var storeCreditOnly = JSON.readTree("{\"reason\": \"*\", \"cash_refund\": false}");

        assertThat(RefundRules.decide(Reason.DAMAGED_ON_ARRIVAL, null, List.of(), facts).kind())
                .isEqualTo(RefundRules.Kind.NEEDS_PERSON); // a policy gap
        assertThat(RefundRules.decide(Reason.DAMAGED_ON_ARRIVAL, damaged, List.of(), facts).kind())
                .isEqualTo(RefundRules.Kind.RETURN_REQUIRED); // over the maximum
        assertThat(RefundRules.decide(Reason.DAMAGED_ON_ARRIVAL, damaged, List.of(storeCreditOnly), facts).detail())
                .contains("store credit only");
        assertThat(RefundRules.decide(Reason.DAMAGED_ON_ARRIVAL, damaged, List.of(),
                new RefundRules.Facts(BigDecimal.ZERO, facts.deliveredOn(), facts.today())).kind())
                .isEqualTo(RefundRules.Kind.INELIGIBLE); // refunded in full already
        assertThat(RefundRules.afterJudgment(damaged, Verdict.UNDECIDED, "", facts.refundableUsd()).kind())
                .isEqualTo(RefundRules.Kind.NEEDS_PERSON);
    }

    private BigDecimal used(TestCustomer customer, String period) {
        return jdbc.sql("select used_usd from refund_exposure where customer_id = :c and period = :p")
                .param("c", customer.id()).param("p", period).query(BigDecimal.class).single();
    }
}
