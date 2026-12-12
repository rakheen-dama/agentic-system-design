package com.agenticsystemdesign.contextengineering.web;

import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.contextengineering.ledger.ContextLedger;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** A run's totals, and the ledger: what each of its model calls saw, section by section. */
@RestController
class RunController {

    private final RunBudget budget;
    private final ContextLedger ledger;

    RunController(RunBudget budget, ContextLedger ledger) {
        this.budget = budget;
        this.ledger = ledger;
    }

    record CallView(int call, String purpose, String model, int messages, List<String> tools,
                    Map<String, Integer> sections, int estimatedInputTokens, Usage usage, double costUsd,
                    long totalMs, List<String> toolCalls, String finish) { }

    @GetMapping("/runs/{id}")
    RunBudget.RunTotals totals(@PathVariable String id) {
        return budget.totals(id).orElseThrow(() -> new NoSuchElementException("No run " + id));
    }

    @GetMapping("/runs/{id}/context")
    List<CallView> context(@PathVariable String id) {
        return ledger.calls(id).stream().map(e -> new CallView(e.call(), e.purpose(), e.model(), e.messages(),
                e.tools(), e.sections(), e.estimatedInputTokens(), e.usage(), e.costUsd(), e.totalMs(), e.toolCalls(),
                e.finish())).toList();
    }

    /** The exact input of one call, laid out the way a chat template would. */
    @GetMapping(value = "/runs/{id}/context/{call}", produces = MediaType.TEXT_PLAIN_VALUE)
    String rendered(@PathVariable String id, @PathVariable int call) {
        return ledger.call(id, call).map(e -> ContextLedger.render(e.request()))
                .orElseThrow(() -> new NoSuchElementException("No call " + call + " in run " + id));
    }
}
