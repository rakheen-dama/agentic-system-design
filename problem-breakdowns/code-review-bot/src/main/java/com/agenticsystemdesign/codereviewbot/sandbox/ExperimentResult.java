package com.agenticsystemdesign.codereviewbot.sandbox;

import com.agenticsystemdesign.codereviewbot.sandbox.Run.Ended;
import java.util.stream.Collectors;

/**
 * The same check on both revisions. Passing before and failing after is good evidence that the change did it. The
 * reverse isn't true: a check that shows nothing may be the wrong check, or the repository's own code may have rigged
 * it, since both run in one process. So a failed experiment never disproves a finding.
 */
public record ExperimentResult(Run base, Run head) {

    public static final String HEADLINE = "Experiment: ";

    public static ExperimentResult notRun(String why) {
        return new ExperimentResult(new Run(Ended.NOT_RUN, why), new Run(Ended.NOT_RUN, why));
    }

    boolean reproduced() {
        return base.ended() == Ended.PASSED && head.ended() == Ended.FAILED;
    }

    /** What the verifier is told. The code's own output stays behind a bar, like all repository text. */
    public String forTheModel() {
        String meaning = reproduced() ? "The failure is reproduced: the check passes before the change and fails after it."
                : base.ended() == Ended.FAILED && head.ended() == Ended.FAILED
                        ? "The check fails on both, so this change didn't cause what it checks."
                        : "This doesn't reproduce the failure, and doesn't disprove it either.";
        return HEADLINE + meaning + "\nBASE " + base.ended() + "\n" + quoted(base) + "HEAD " + head.ended() + "\n"
                + quoted(head);
    }

    private static String quoted(Run run) {
        return run.output().lines().limit(12).map(l -> "output| " + l.substring(0, Math.min(l.length(), 300)) + "\n")
                .collect(Collectors.joining());
    }
}
