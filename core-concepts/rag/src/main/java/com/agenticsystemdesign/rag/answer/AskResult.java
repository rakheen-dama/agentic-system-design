package com.agenticsystemdesign.rag.answer;

import com.agenticsystemdesign.rag.budget.RunBudget.RunTotals;
import com.agenticsystemdesign.rag.retrieve.ContextSet;
import com.agenticsystemdesign.rag.trace.Stages.Stage;
import java.util.List;

/**
 * Everything one {@code /ask} produced: the checked answer, the passages it was built from, where the time went
 * and what it cost. The trace id is also the budget run's id, so the call log and the trace line up.
 */
public record AskResult(String traceId, String conversationId, String userId, Answer answer, ContextSet context,
                        List<Stage> stages, RunTotals totals) {

    public AskResult {
        stages = List.copyOf(stages);
    }
}
