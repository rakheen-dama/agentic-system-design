package com.agenticsystemdesign.supportagent.resolution;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.supportagent.cases.CaseStore;
import com.agenticsystemdesign.supportagent.commerce.CommerceFaults;
import com.agenticsystemdesign.supportagent.support.SupportTestSupport;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;

/** The resolution tests' shared steps: open a case, check a refund, show the card and confirm it. */
abstract class ResolutionTestSupport extends SupportTestSupport {

    @Autowired protected Resolution resolution;
    @Autowired protected CaseStore cases;
    @Autowired protected CommerceFaults faults;

    @AfterEach
    void clearFaults() {
        faults.clear();
    }

    /** A new chat: a new case for the customer. */
    protected String openCase(TestCustomer customer) {
        return cases.openOrFind(customer.id(), "first-" + UUID.randomUUID()).caseId();
    }

    protected ActionView check(String caseId, TestCustomer customer, String orderId, String itemId, Reason reason) {
        return resolution.checkRefund(new CheckRequest(caseId, customer.id(), orderId, itemId, reason, caseId));
    }

    /** Check, show the card (issue_refund) and confirm it with the card's hash: the happy path up to commerce. */
    protected ActionView checkedIssuedAndConfirmed(String caseId, TestCustomer customer, String orderId, String itemId,
                                                   Reason reason) {
        return issuedAndConfirmed(caseId, customer, check(caseId, customer, orderId, itemId, reason));
    }

    protected ActionView issuedAndConfirmed(String caseId, TestCustomer customer, ActionView check) {
        assertThat(check.decision()).as(check.detail()).isEqualTo(Decision.ELIGIBLE);
        ActionView card = resolution.requestIssue(caseId, customer.id(), check.actionId());
        return resolution.confirm(caseId, customer.id(), card.actionId(), card.bindingHash());
    }

    /** How many refunds commerce has for the item, and their total. */
    protected record CommerceRefunds(long count, BigDecimal totalUsd) { }

    protected CommerceRefunds commerceRefunds(String itemId) {
        return jdbc.sql("select count(*) as n, coalesce(sum(amount_usd), 0) as total from commerce.refunds "
                        + "where item_id = :i")
                .param("i", itemId)
                .query((rs, n) -> new CommerceRefunds(rs.getLong("n"), rs.getBigDecimal("total"))).single();
    }

    protected BigDecimal refundedOnLine(String itemId) {
        return jdbc.sql("select refunded_usd from commerce.order_lines where item_id = :i").param("i", itemId)
                .query(BigDecimal.class).single();
    }
}
