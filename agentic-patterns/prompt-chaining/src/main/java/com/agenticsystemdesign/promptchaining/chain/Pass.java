package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.chain.ChainReport.Attempt;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Status;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Step;
import com.agenticsystemdesign.promptchaining.check.CheckedText;
import com.agenticsystemdesign.promptchaining.check.Outcome;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.TextKind;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What one pass over a chain has done so far. Only {@link ChainRecord} uses it, under its own lock. */
final class Pass {

    private final String runId;
    private final Map<String, Step> steps = new LinkedHashMap<>(); // in the order in which they began
    private final Map<TextKind, String> texts = new EnumMap<>(TextKind.class);
    private Status status = Status.RUNNING;
    private String currentStep;
    private List<String> problems = List.of();

    Pass(String runId) {
        this.runId = runId;
    }

    boolean isRunning() {
        return status == Status.RUNNING;
    }

    void begin(String step) {
        steps.put(step, new Step(step, false, false, List.of()));
        currentStep = step;
    }

    void reused(String step, boolean repaired) {
        steps.put(step, new Step(step, true, repaired, List.of()));
    }

    /** @return whether the step has passed, and only after a repair */
    boolean attempt(String step, String reply, Outcome<?> outcome) {
        List<Attempt> attempts = new ArrayList<>(steps.get(step).attempts());
        attempts.add(new Attempt(reply, outcome.reasons()));
        boolean repaired = outcome instanceof Passed<?> && attempts.size() > 1;
        steps.put(step, new Step(step, false, repaired, List.copyOf(attempts)));
        return repaired;
    }

    /** The only way for texts to get in: all of them, checked, at the end. */
    void done(CheckedText... checked) {
        for (CheckedText text : checked) {
            texts.put(text.kind(), text.text());
        }
        status = Status.DONE;
    }

    void stopped(List<String> reasons) {
        problems = reasons;
        status = Status.STOPPED;
    }

    ChainReport report(String chainId, Exhibit exhibit) {
        return new ChainReport(chainId, runId, exhibit.id(), exhibit.notes(), status,
                status == Status.STOPPED ? currentStep : null, problems, List.copyOf(steps.values()),
                new EnumMap<>(texts));
    }
}
