package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.gate.Ran;

/** What came of a query that the model was asked to write. No case holds the model's own words. */
public sealed interface OneOffAnswer {

    record Answered(Ran ran) implements OneOffAnswer { }

    /** The model said that the tables can't answer the question. */
    record No() implements OneOffAnswer { }

    /** The model said that the question can mean two things. */
    record Asks() implements OneOffAnswer { }

    record GaveUp(int attempts, String lastProblem) implements OneOffAnswer { }

    record TooSlow() implements OneOffAnswer { }
}
