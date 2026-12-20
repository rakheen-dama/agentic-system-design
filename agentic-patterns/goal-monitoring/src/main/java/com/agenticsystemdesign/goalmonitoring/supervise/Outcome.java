package com.agenticsystemdesign.goalmonitoring.supervise;

import com.agenticsystemdesign.goalmonitoring.goal.Measurement;
import java.util.Locale;
import java.util.Objects;

/** How a run ended. Every ending carries the measurement of the rota it returns, so none can hide what is open. */
public sealed interface Outcome {

    /** Of the rota this run returns. */
    Measurement measured();

    /** The goal is reached. This is the completion gate: without the probe's proof, it can't be built. */
    record Achieved(Measurement.Proof proof) implements Outcome {
        public Achieved {
            Objects.requireNonNull(proof);
        }

        @Override
        public Measurement measured() {
            return proof.measured();
        }
    }

    /** The agent said so, and at this level nobody checked. The measurement is taken all the same. */
    record Claimed(String summary, Measurement measured) implements Outcome { }

    /** A normal ending: what there is, what is missing, and why a person has to go on from here. */
    record HandedOver(Measurement measured, String why) implements Outcome { }

    /** The turn cap, the run's budget, or a model that went away. */
    record Stopped(Measurement measured, String why) implements Outcome { }

    /** For the report, such as {@code HANDED_OVER}. */
    default String label() {
        return getClass().getSimpleName().replaceAll("(?<=[a-z])(?=[A-Z])", "_").toUpperCase(Locale.ROOT);
    }
}
