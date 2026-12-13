package com.agenticsystemdesign.supportagent.resolution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Components 9 and 11: the Resolution Service owns the amount and the permission to act, and money moves only after
 * the customer confirms a card bound to the item and the amount. The model can propose a check id; nothing else.
 */
class RefundConfirmationTest extends ResolutionTestSupport {

    @Test
    void aRefundMovesOnlyTheCheckedItemsAmountAndOnlyAfterTheCustomerConfirmsIt() {
        TestCustomer dana = newCustomer();
        String caseId = openCase(dana);
        String order = dana.order("O-1001");
        String coffeeMaker = dana.item("I-1001-1");

        // The check: amount from the order line, decided under the policy version that governs the purchase.
        ActionView check = check(caseId, dana, order, coffeeMaker, Reason.DAMAGED_ON_ARRIVAL);
        assertThat(check.decision()).isEqualTo(Decision.ELIGIBLE);
        assertThat(check.status()).isEqualTo(ActionStatus.CHECKED);
        assertThat(check.amountUsd()).isEqualByComparingTo("49.99");
        assertThat(check.risk()).isEqualTo(Risk.LOW);
        assertThat(check.policyId()).isEqualTo("damaged-on-arrival");
        assertThat(check.policyVersion()).isEqualTo(2);
        assertThat(check.itemName()).isEqualTo("Brewline 12-cup coffee maker");
        assertThat(check.detail()).startsWith("damaged-on-arrival v2: refund $49.99 without a return");

        // A check is bound to its case and customer: its id is useless anywhere else.
        String otherCase = openCase(dana);
        assertThatThrownBy(() -> resolution.requestIssue(otherCase, dana.id(), check.actionId()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no refund check");
        TestCustomer someoneElse = newCustomer();
        assertThatThrownBy(() -> resolution.requestIssue(caseId, someoneElse.id(), check.actionId()))
                .isInstanceOf(IllegalArgumentException.class);

        // issue_refund shows a card with the binding hash; nothing has moved in commerce.
        ActionView card = resolution.requestIssue(caseId, dana.id(), check.actionId());
        assertThat(card.status()).isEqualTo(ActionStatus.AWAITING_CONFIRMATION);
        assertThat(card.bindingHash()).isEqualTo(BindingHash.of(card.actionId(), order, coffeeMaker,
                new BigDecimal("49.99"), "damaged-on-arrival", 2));
        assertThat(commerceRefunds(coffeeMaker).count()).isZero();

        // A confirmation that doesn't match the card (a stale card, another amount) moves nothing.
        String wrong = BindingHash.of(card.actionId(), order, coffeeMaker, new BigDecimal("499.90"),
                "damaged-on-arrival", 2);
        assertThatThrownBy(() -> resolution.confirm(caseId, dana.id(), card.actionId(), wrong))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("nothing was moved");
        assertThat(resolution.view(card.actionId()).status()).isEqualTo(ActionStatus.AWAITING_CONFIRMATION);
        assertThat(commerceRefunds(coffeeMaker).count()).isZero();

        // The customer confirms the card: SUBMITTING, then commerce refunds exactly that line, that amount, once.
        ActionView confirmed = resolution.confirm(caseId, dana.id(), card.actionId(), card.bindingHash());
        assertThat(confirmed.status()).isEqualTo(ActionStatus.SUBMITTING);
        ActionView done = resolution.submit(card.actionId());
        assertThat(done.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(done.operationId()).isNotNull();
        assertThat(commerceRefunds(coffeeMaker)).isEqualTo(new CommerceRefunds(1, new BigDecimal("49.99")));
        assertThat(refundedOnLine(coffeeMaker)).isEqualByComparingTo("49.99");

        // The audit trail: who moved it, step by step.
        List<String> trail = jdbc.sql("select to_status || ' by ' || actor from action_transitions "
                        + "where action_id = :id order by at, to_status")
                .param("id", card.actionId()).query(String.class).list();
        assertThat(trail).containsExactly("CHECKED by agent", "AWAITING_CONFIRMATION by agent",
                "SUBMITTING by customer", "SUCCEEDED by system");

        // The mug set was reported 15 days after delivery: ineligible, and issue_refund refuses it.
        ActionView mugs = check(caseId, dana, dana.order("O-1002"), dana.item("I-1002-2"), Reason.DAMAGED_ON_ARRIVAL);
        assertThat(mugs.decision()).isEqualTo(Decision.INELIGIBLE);
        assertThat(mugs.detail()).contains("reported 15 days after delivery; this policy allows 7");
        assertThatThrownBy(() -> resolution.requestIssue(caseId, dana.id(), mugs.actionId()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not a refund");
    }
}
