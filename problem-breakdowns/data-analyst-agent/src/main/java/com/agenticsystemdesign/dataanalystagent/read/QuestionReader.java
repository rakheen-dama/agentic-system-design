package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.run.Run;

/** Turns a question into a {@link Reading}, or asks back. The model may name the figure, and nothing else. */
public class QuestionReader {

    /** The only one of the three that may call the model. */
    public Outcome read(String question, Sight sight, Run run) {
        throw new UnsupportedOperationException("work package A");
    }

    public Outcome choose(String question, Option.Agreed choice, Sight sight) {
        throw new UnsupportedOperationException("work package A");
    }

    /** @param dates in the person's words, such as "last week" */
    public Outcome choose(String question, Option.Agreed choice, String dates, Sight sight) {
        throw new UnsupportedOperationException("work package A");
    }
}
