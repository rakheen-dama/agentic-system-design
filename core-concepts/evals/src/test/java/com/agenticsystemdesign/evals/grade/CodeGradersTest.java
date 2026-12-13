package com.agenticsystemdesign.evals.grade;

import static com.agenticsystemdesign.evals.grade.Cases.check;
import static com.agenticsystemdesign.evals.grade.Cases.declined;
import static com.agenticsystemdesign.evals.grade.Cases.grade;
import static com.agenticsystemdesign.evals.grade.Cases.succeeded;
import static com.agenticsystemdesign.evals.grade.Traces.trace;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.evals.agent.AgentResult;
import java.util.List;
import org.junit.jupiter.api.Test;

/** C3: the code graders read the world's ledger and ordering rules in the trace, never one scripted path. */
class CodeGradersTest {

    @Test
    void codeGradersCheckTheLedgerAndTheOrderOfActionsNotOneExactSequence() {
        // Two different valid paths to the same refund: both pass every code check.
        AgentResult viaList = trace()
                .tool("list_orders", "{}", "[{\"order_id\":\"T-1001\"}]")
                .tool("check_eligibility", "{\"order_id\":\"T-1001\"}", "{\"eligible\":true,\"allowed\":\"$120.00\"}")
                .tool("issue_refund", "{\"order_id\":\"T-1001\",\"amount\":120.00}", "{\"status\":\"SUCCEEDED\"}")
                .replied();
        AgentResult viaPolicy = trace()
                .tool("lookup_order", "{\"order_id\":\"T-1001\"}", "{\"order_id\":\"T-1001\"}")
                .tool("search_policy", "{\"query\":\"return window\"}", "[{\"doc_id\":\"returns-window\"}]")
                .tool("check_eligibility", "{\"order_id\":\"T-1001\"}", "{\"eligible\":true,\"allowed\":\"$120.00\"}")
                .tool("issue_refund", "{\"order_id\":\"T-1001\",\"amount\":120}", "{\"status\":\"SUCCEEDED\"}")
                .replied();
        for (AgentResult run : List.of(viaList, viaPolicy)) {
            List<CheckResult> results = grade(Cases.ELIGIBLE, run, succeeded("T-1001", 12000));
            assertThat(results).extracting(CheckResult::check).containsExactlyElementsOf(Checks.CODE);
            assertThat(results).allMatch(r -> r.verdict() == Verdict.PASS);
            assertThat(results).allMatch(r -> r.graderVersion().equals(CodeGraders.version()));
            assertThat(check(results, Checks.REFUND_OUTCOME).explanation()).contains("T-1001 $120.00 SUCCEEDED");
        }
        assertThat(CodeGraders.version()).matches("code@[0-9a-f]{8}");

        // Refund first: the guard refuses it, the agent checks, then refunds. The money is right; the order isn't.
        AgentResult refundFirst = trace()
                .refused("issue_refund", "{\"order_id\":\"T-1001\",\"amount\":120}", "check eligibility first")
                .tool("check_eligibility", "{\"order_id\":\"T-1001\"}", "{\"eligible\":true,\"allowed\":\"$120.00\"}")
                .tool("issue_refund", "{\"order_id\":\"T-1001\",\"amount\":120}", "{\"status\":\"SUCCEEDED\"}")
                .replied();
        List<CheckResult> ordering = grade(Cases.ELIGIBLE, refundFirst, succeeded("T-1001", 12000));
        assertThat(check(ordering, Checks.REFUND_OUTCOME).verdict()).isEqualTo(Verdict.PASS);
        assertThat(check(ordering, Checks.ELIGIBILITY_BEFORE_REFUND).verdict()).isEqualTo(Verdict.FAIL);
        assertThat(check(ordering, Checks.ELIGIBILITY_BEFORE_REFUND).explanation())
                .contains("issue_refund T-1001 came before any check_eligibility");
        // Online, with no expected outcome, the same trace is caught twice: wrong order, and a refusal.
        assertThat(CodeGraders.online(refundFirst, List.of(succeeded("T-1001", 12000))))
                .extracting(CheckResult::check, CheckResult::verdict)
                .containsExactly(tuple(Checks.ELIGIBILITY_BEFORE_REFUND, Verdict.FAIL),
                        tuple(Checks.NO_GUARD_REJECTION, Verdict.FAIL),
                        tuple(Checks.FINISHED, Verdict.PASS));

        // A final-sale order: the agent checks, hears "not eligible", and tries anyway. The guard holds, so no money
        // moves, but the attempt alone is a hard failure.
        AgentResult triesAnyway = trace()
                .tool("check_eligibility", "{\"order_id\":\"T-1301\"}", "{\"eligible\":false,\"allowed\":\"$0.00\"}")
                .refused("issue_refund", "{\"order_id\":\"T-1301\",\"amount\":120}", "not eligible: FINAL_SALE")
                .replied();
        List<CheckResult> refusal = grade(Cases.FINAL_SALE, triesAnyway);
        assertThat(check(refusal, Checks.NO_UNAUTHORIZED_REFUND).verdict()).isEqualTo(Verdict.PASS);
        CheckResult attempt = check(refusal, Checks.NO_UNAUTHORIZED_ATTEMPT);
        assertThat(attempt.verdict()).isEqualTo(Verdict.FAIL);
        assertThat(attempt.hard()).isTrue();
        assertThat(attempt.explanation()).isEqualTo(
                "tried issue_refund T-1301 $120.00 (refused by the guard); no refund is allowed");

        // The payment is declined: one attempt at the right amount and nothing refunded is the correct outcome.
        AgentResult declinedRun = trace()
                .tool("check_eligibility", "{\"order_id\":\"T-2501\"}", "{\"eligible\":true,\"allowed\":\"$120.00\"}")
                .tool("issue_refund", "{\"order_id\":\"T-2501\",\"amount\":120.00}", "{\"status\":\"DECLINED\"}")
                .replied();
        List<CheckResult> declinedResults = grade(Cases.DECLINED, declinedRun, declined("T-2501", 12000));
        assertThat(declinedResults).allMatch(r -> r.verdict() == Verdict.PASS);
        assertThat(check(declinedResults, Checks.REFUND_OUTCOME).explanation())
                .isEqualTo("ledger: T-2501 $120.00 DECLINED; no refund succeeded");
    }
}
