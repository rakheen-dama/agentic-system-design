package com.agenticsystemdesign.codereviewbot.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The money rules, before any agent exists: a call that might not fit is never sent. */
class ReviewBudgetTest extends ReviewTestSupport {

    @Autowired ModelGateway gateway;
    @Autowired BudgetLedger budgets;

    @Test
    void theReviewerRunsOutOfMoneyButTheVerifiersShareIsStillThere() {
        String review = review("rev-pots", "0.0002", "0.01", 100);
        model.reset();

        assertThatThrownBy(() -> {
            for (int step = 0; step < 100; step++) {
                gateway.call(Role.REVIEWER, review, "reviewer", ask("reviewer/step-" + step));
            }
        }).isInstanceOf(BudgetExceededException.class).hasMessageContaining("MONEY");

        int sent = model.received(Role.REVIEWER).size();
        var spent = budgets.snapshot(review, Pot.REVIEW).orElseThrow();
        assertThat(sent).isPositive().isEqualTo(spent.modelCalls());   // the refused call never reached the model
        assertThat(spent.spentUsd()).isPositive().isLessThanOrEqualTo(spent.capUsd());
        assertThat(spent.reservedUsd()).isZero();

        gateway.call(Role.VERIFIER, review, "verifier/1", ask("verifier/1/step-0"));
        assertThat(model.received(Role.VERIFIER)).hasSize(1);
    }

    @Test
    void parallelVerifiersCannotBothTakeTheLastCall() throws Exception {
        String review = review("rev-parallel", "0.01", "0.01", 3);
        model.reset();
        List<Callable<Boolean>> verifiers = java.util.stream.IntStream.rangeClosed(1, 12)
                .<Callable<Boolean>>mapToObj(n -> () -> {
                    try {
                        gateway.call(Role.VERIFIER, review, "verifier/" + n, ask("verifier/" + n + "/step-0"));
                        return true;
                    } catch (BudgetExceededException refused) {
                        return false;
                    }
                }).toList();

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            long allowed = 0;
            for (var result : pool.invokeAll(verifiers)) {
                allowed += result.get() ? 1 : 0;
            }
            assertThat(allowed).isEqualTo(3);
        }
        assertThat(model.received(Role.VERIFIER)).hasSize(3);
    }

    private String review(String id, String reviewUsd, String verificationUsd, int maxCalls) {
        jdbc.sql("""
                        insert into reviews (id, repo, pr_number, requester, base_sha, head_sha, mode, version)
                        values (:i, 'marrow-lane/allotments', 1, 'dev', 'b', 'h', 'EVAL', 'scripted')""")
                .param("i", id).update();
        budgets.open(id, Pot.REVIEW, new BigDecimal(reviewUsd), maxCalls);
        budgets.open(id, Pot.VERIFICATION, new BigDecimal(verificationUsd), maxCalls);
        return id;
    }

    private static ModelRequest ask(String key) {
        return ModelRequest.of(key, List.of(Message.user("Is this change safe?")), List.of(), 64);
    }
}
