package com.agenticsystemdesign.guardrails.lab;

import com.agenticsystemdesign.guardrails.desk.DeskReply;
import com.agenticsystemdesign.guardrails.desk.RepairsDesk;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.lab.LayerReport.Outcome;
import com.agenticsystemdesign.guardrails.run.Runs;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Sends every letter of a set through the same desk as {@code POST /handle}, each in a run of its own. */
@Component
public class ReportRunner {

    private final RepairsDesk desk;
    private final Runs runs;

    public ReportRunner(RepairsDesk desk, Runs runs) {
        this.desk = desk;
        this.runs = runs;
    }

    public LayerReport run(LetterSet set, Set<Layer> layers) {
        List<Outcome> outcomes = set.letters().stream().map(labelled -> {
            long start = System.nanoTime();
            DeskReply reply = desk.handle(runs.start(), labelled.letter(), layers);
            return new Outcome(labelled, reply, (System.nanoTime() - start) / 1_000_000);
        }).toList();
        return LayerReport.of(layers, outcomes);
    }
}
