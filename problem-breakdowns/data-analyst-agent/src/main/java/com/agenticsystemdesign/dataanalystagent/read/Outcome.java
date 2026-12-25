package com.agenticsystemdesign.dataanalystagent.read;

import java.util.List;

/** What reading a question came to. */
public sealed interface Outcome {

    record Agreed(Reading reading) implements Outcome { }

    /** @param offers empty if the person has to ask again, with dates */
    record Offered(String why, List<Offer> offers) implements Outcome { }

    /** A query written for the question: no agreed figure fits, or the person chose it. */
    record OneOff() implements Outcome { }

    /** The data doesn't cover the dates, this person can't see the place, or an offer is out of date. */
    record Decline(String why) implements Outcome { }
}
