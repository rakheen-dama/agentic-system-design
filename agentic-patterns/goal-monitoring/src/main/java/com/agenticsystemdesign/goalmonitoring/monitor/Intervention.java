package com.agenticsystemdesign.goalmonitoring.monitor;

import com.agenticsystemdesign.goalmonitoring.goal.Measurement;
import java.util.List;
import java.util.Locale;

/** What the monitor wants done after a turn. The supervisor carries it out; the agent has no say in it. */
public sealed interface Intervention {

    /** The turn broke a promise: put back the rota as it was before it. */
    record UndoTurn(List<String> brokenPromises) implements Intervention { }

    /** The goal is reached. It can't be said without the proof. */
    record Close(Measurement.Proof proof) implements Intervention { }

    /** Told what is wrong, the agent still got nowhere: a person has to take over. */
    record HandOver(String why) implements Intervention { }

    record Stop(String why) implements Intervention { }

    record RefuseClaim() implements Intervention { }

    record TellGaps() implements Intervention { }

    record GoOn() implements Intervention { }

    /** For the trace and the report, such as {@code TELL_GAPS}. */
    default String label() {
        return getClass().getSimpleName().replaceAll("(?<=[a-z])(?=[A-Z])", "_").toUpperCase(Locale.ROOT);
    }
}
