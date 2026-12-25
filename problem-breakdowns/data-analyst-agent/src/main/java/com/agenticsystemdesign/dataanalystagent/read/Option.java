package com.agenticsystemdesign.dataanalystagent.read;

import java.util.List;

/** What a person can pick when the desk asks back. */
public sealed interface Option {

    /** @param ignoring the words of the question that this figure leaves out */
    record Agreed(String figure, List<String> ignoring) implements Option { }

    record WriteQuery() implements Option { }
}
