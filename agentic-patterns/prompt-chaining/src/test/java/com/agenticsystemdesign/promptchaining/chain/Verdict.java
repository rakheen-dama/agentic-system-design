package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.chain.ChainReport.Attempt;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Status;
import com.agenticsystemdesign.promptchaining.check.FactSheet;
import java.util.List;

/** How the live test grades one object, against a key that a person wrote. */
enum Verdict {

    RIGHT, RIGHTLY_STOPPED, WRONGLY_STOPPED, WRONG_BUT_PASSED,

    /** An outage or a limit. It says nothing about the model or the gate: the live test fails, and doesn't count it. */
    NO_ANSWER;

    /** @param maker null if the notes don't lead to anybody in the makers file: then the only right thing is to stop */
    record Key(String maker, Integer year) { }

    /** Grades the facts step alone: what became of the texts after it is no news about the facts. */
    static Verdict ofFacts(Key key, ChainReport report) {
        List<Attempt> attempts = report.steps().getFirst().attempts();
        if (!attempts.isEmpty() && attempts.getLast().problems().isEmpty()) {
            FactSheet passed = FactSheet.read(attempts.getLast().reply());
            return passed.equals(new FactSheet(key.maker(), key.year())) ? RIGHT : WRONG_BUT_PASSED;
        }
        if (brokeOff(report)) {
            return NO_ANSWER;
        }
        return key.maker() == null ? RIGHTLY_STOPPED : WRONGLY_STOPPED;
    }

    /** Whether something else than a gate ended the pass. A pass that a gate ended gives that gate's own reasons. */
    static boolean brokeOff(ChainReport report) {
        if (report.status() == Status.DONE) {
            return false;
        }
        List<Attempt> attempts = report.steps().getLast().attempts();
        return attempts.isEmpty() || !attempts.getLast().problems().equals(report.problems());
    }

    /** For an answer that no gate has judged. Where nobody fits, saying so is right, whatever the texts then say. */
    static boolean isRight(Key key, FactSheet answer) {
        return key.maker() == null ? FactSheet.NOT_LISTED.equals(answer.maker())
                : answer.equals(new FactSheet(key.maker(), key.year()));
    }
}
