package com.agenticsystemdesign.dataanalystagent.read;

import java.util.List;

/** What reading a question came to. */
public sealed interface Outcome {

    record Read(Reading reading) implements Outcome { }

    /** @param needsDates the question has no dates: whoever answers gives them, with the one option */
    record Ask(String why, boolean needsDates, List<Option> options) implements Outcome { }

    /** No agreed figure fits. */
    record OneOff() implements Outcome { }

    /** The data doesn't cover the dates, or this person can't see the place. */
    record Decline(String why) implements Outcome { }
}
