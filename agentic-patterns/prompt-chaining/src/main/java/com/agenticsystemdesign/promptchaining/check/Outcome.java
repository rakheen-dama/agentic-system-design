package com.agenticsystemdesign.promptchaining.check;

import java.util.List;

/** What a gate says about one reply of the model. */
public sealed interface Outcome<T> {

    /** The reply is good: here is the checked value, ready for the next step. */
    record Passed<T>(T value) implements Outcome<T> { }

    /** The reply has mistakes: worth sending back once, with the reasons. */
    record Refused<T>(List<String> problems) implements Outcome<T> { }

    /** The model says that it doesn't know. Never sent back: asked again, it names somebody. */
    record NoAnswer<T>(String why) implements Outcome<T> { }

    /** The reasons, in words for a person; none if the reply passed. */
    default List<String> reasons() {
        return switch (this) {
            case Passed<T> passed -> List.of();
            case Refused<T>(List<String> problems) -> problems;
            case NoAnswer<T>(String why) -> List.of(why);
        };
    }
}
