package com.agenticsystemdesign.planning.plan;

import java.util.List;
import java.util.Optional;

/** A step that has been done, and how it really ended. */
public record Finished(Step step, Tool.Result result) {

    /** How a tool last ended for a batch, if it was used on it. */
    public static Optional<Finished> last(List<Finished> finished, String tool, String batch) {
        return finished.reversed().stream()
                .filter(done -> done.step().tool().equals(tool) && done.step().batch().equals(batch)).findFirst();
    }

    /** The shops that the steps done so far found for a batch. */
    public static List<String> shopsOf(List<Finished> finished, String batch) {
        return finished.reversed().stream().filter(done -> done.step().batch().equals(batch))
                .map(done -> done.result().shops()).filter(shops -> !shops.isEmpty()).findFirst().orElse(List.of());
    }
}
