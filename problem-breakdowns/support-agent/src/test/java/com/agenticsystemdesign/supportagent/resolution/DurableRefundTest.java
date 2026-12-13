package com.agenticsystemdesign.supportagent.resolution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.supportagent.AgentProperties.CommerceSettings.Endpoint;
import com.agenticsystemdesign.supportagent.commerce.CommerceUnavailableException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/**
 * Component 12: a refund whose answer was lost. On an endpoint that deduplicates, the retry carries the same key (the
 * action id) and gets the first operation back. On a legacy endpoint that can neither deduplicate nor be asked, the
 * unknown outcome goes to REVIEW for a person, and nothing is sent again.
 */
class DurableRefundTest extends ResolutionTestSupport {

    @Test
    void aRefundWhoseResponseWasLostIsNeverIssuedTwice() {
        // Dedupe endpoint: commerce commits the refund, then the answer is lost.
        TestCustomer dana = newCustomer();
        String caseId = openCase(dana);
        String coffeeMaker = dana.item("I-1001-1");
        ActionView confirmed = checkedIssuedAndConfirmed(caseId, dana, dana.order("O-1001"), coffeeMaker,
                Reason.DAMAGED_ON_ARRIVAL);
        faults.loseNextResponses(1);
        assertThatThrownBy(() -> resolution.submit(confirmed.actionId()))
                .isInstanceOf(CommerceUnavailableException.class);
        assertThat(resolution.view(confirmed.actionId()).status()).isEqualTo(ActionStatus.SUBMITTING);
        assertThat(commerceRefunds(coffeeMaker).count()).isEqualTo(1); // it did happen; we just don't know yet

        // The retry sends the same key: commerce answers with the first operation, and refunds nothing more.
        ActionView retried = resolution.submit(confirmed.actionId());
        assertThat(retried.status()).isEqualTo(ActionStatus.SUCCEEDED);
        String firstOperation = jdbc.sql("select operation_id from commerce.refunds where idempotency_key = :k")
                .param("k", confirmed.actionId()).query(String.class).single();
        assertThat(retried.operationId()).isEqualTo(firstOperation);
        assertThat(commerceRefunds(coffeeMaker)).isEqualTo(new CommerceRefunds(1, new BigDecimal("49.99")));
        assertThat(refundedOnLine(coffeeMaker)).isEqualByComparingTo("49.99");

        // Legacy endpoint: no key, no lookup. A lost answer is an unknown outcome: REVIEW, never a resend.
        TestCustomer kim = newCustomer();
        String kimCase = openCase(kim);
        String kimCoffeeMaker = kim.item("I-1001-1");
        ActionView kimConfirmed = checkedIssuedAndConfirmed(kimCase, kim, kim.order("O-1001"), kimCoffeeMaker,
                Reason.DAMAGED_ON_ARRIVAL);
        faults.useEndpoint(Endpoint.LEGACY);
        faults.loseNextResponses(1);
        ActionView review = resolution.submit(kimConfirmed.actionId());
        assertThat(review.status()).isEqualTo(ActionStatus.REVIEW);
        assertThat(review.detail()).contains("nothing is resent");
        assertThat(commerceRefunds(kimCoffeeMaker).count()).isEqualTo(1);

        assertThat(resolution.submit(kimConfirmed.actionId()).status()).isEqualTo(ActionStatus.REVIEW);
        assertThat(commerceRefunds(kimCoffeeMaker)).isEqualTo(new CommerceRefunds(1, new BigDecimal("49.99")));
    }
}
