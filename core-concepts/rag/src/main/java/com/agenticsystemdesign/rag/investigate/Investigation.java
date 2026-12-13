package com.agenticsystemdesign.rag.investigate;

import com.agenticsystemdesign.rag.answer.Answer;
import com.agenticsystemdesign.rag.budget.RunBudget.RunTotals;
import com.agenticsystemdesign.rag.trace.Stages.Stage;
import java.util.List;

/**
 * What one investigation produced.
 *
 * @param stopReason which cap ended it, in words; empty when the model answered
 * @param answer     the final answer (or the best partial one at a cap), its citations resolved by the server
 * @param modelTurns model calls made, malformed ones included
 */
public record Investigation(String traceId, String userId, String question, Outcome outcome, String stopReason,
                            Answer answer, List<InvestigationEvent> events, List<Stage> stages, int modelTurns,
                            RunTotals totals) {

    public Investigation {
        events = List.copyOf(events);
        stages = List.copyOf(stages);
    }

    public enum Outcome {
        ANSWERED, STEP_LIMIT, TIME_LIMIT, BUDGET_LIMIT, CONTEXT_LIMIT, REPAIR_LIMIT
    }
}
