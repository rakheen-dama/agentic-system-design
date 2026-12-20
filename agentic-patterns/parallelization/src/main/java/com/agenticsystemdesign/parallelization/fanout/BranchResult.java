package com.agenticsystemdesign.parallelization.fanout;

import java.time.Duration;

/**
 * How a branch ended. There is no null and no empty value standing in for "it didn't work": whoever combines the
 * results has to say what each of the three means.
 */
public sealed interface BranchResult<T> {

    String id();

    /** How long the branch worked; for one that never started, how long it waited. */
    Duration elapsed();

    record Done<T>(String id, T value, Duration elapsed) implements BranchResult<T> { }

    record Failed<T>(String id, Failure failure, Duration elapsed) implements BranchResult<T> { }

    /** @param started false if the group's deadline came before a slot did: nothing was sent and nothing was paid */
    record TimedOut<T>(String id, boolean started, Duration elapsed) implements BranchResult<T> { }

    /** @param detail the rest of the sentence that {@link FailureKind#text} starts */
    record Failure(FailureKind kind, String detail) { }

    enum FailureKind {
        /** The call was sent, and the model gave no reply. */
        MODEL_ERROR("the model failed"),
        /** A reply came back, but not one that can be trusted: broken, cut off or against the schema. */
        UNUSABLE_ANSWER("the model's answer was unusable"),
        /** The call was never sent: one of the run's limits refused it. */
        LIMIT_REFUSED("not sent"),
        /** A bug on our side. It costs this branch, not its neighbours. */
        INTERNAL_ERROR("an internal error");

        private final String text;

        FailureKind(String text) {
            this.text = text;
        }

        public String text() {
            return text;
        }
    }
}
