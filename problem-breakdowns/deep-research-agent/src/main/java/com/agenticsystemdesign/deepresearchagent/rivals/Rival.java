package com.agenticsystemdesign.deepresearchagent.rivals;

import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import java.util.Optional;

/**
 * A simpler version, to compare this module with. Nothing in the module's path knows it: only the endpoint
 * calls it. Its run pays for its calls, and keeps its searches and its pages. A refused call or an outage is
 * thrown, not answered.
 */
public interface Rival {

    Version version();

    Answer answer(Question question, Asked asked, Run run);

    /** The whole of what the town asks, without a list. Only one agent takes that. */
    default Optional<Answer> answer(Asked asked, Run run) {
        return Optional.empty();
    }
}
