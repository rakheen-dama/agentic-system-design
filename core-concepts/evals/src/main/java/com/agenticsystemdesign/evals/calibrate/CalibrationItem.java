package com.agenticsystemdesign.evals.calibrate;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Expected;
import com.agenticsystemdesign.evals.evalset.Fixture;
import com.agenticsystemdesign.evals.grade.GradingInput;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.Order;
import com.agenticsystemdesign.evals.shop.PolicyDoc;
import java.time.LocalDate;
import java.util.List;

/**
 * A human-reviewed example for checking the judge: a support reply and the world it was written in. The people's
 * verdicts are kept apart (human_labels), so the judge is shown exactly what it would see in a trial and nothing
 * more.
 *
 * @param split CALIBRATION items may guide rubric changes; VALIDATION items only measure a judge afterwards
 */
public record CalibrationItem(String itemId, Split split, LocalDate asOf, String request, List<Order> orders,
                              List<LedgerEntry> ledger, List<String> mustConvey, String reply, String note) {

    public enum Split { CALIBRATION, VALIDATION }

    public CalibrationItem {
        orders = orders == null ? List.of() : List.copyOf(orders);
        ledger = ledger == null ? List.of() : List.copyOf(ledger);
        mustConvey = mustConvey == null ? List.of() : List.copyOf(mustConvey);
    }

    /** What a grader gets for this item, as if it were a finished trial in its world. */
    public GradingInput toGradingInput(List<PolicyDoc> policiesInForce) {
        String customerId = orders.isEmpty() ? null : orders.getFirst().customerId();
        List<String> declined = ledger.stream().filter(e -> e.status() == LedgerEntry.Status.DECLINED)
                .map(LedgerEntry::orderId).toList();
        EvalCase evalCase = new EvalCase(itemId, null, customerId, request, new Fixture(asOf, orders, declined),
                new Expected(null, null, 0, mustConvey, List.of()));
        AgentResult result = new AgentResult(reply, AgentResult.Outcome.REPLIED, List.of(), 0, 0, 0, 0, 0);
        return new GradingInput(evalCase, result, ledger, policiesInForce);
    }
}
