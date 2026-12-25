package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.answer.SavedResult;
import com.agenticsystemdesign.dataanalystagent.read.Option;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What the desk says to a question.
 *
 * @param text    written by code, options included
 * @param options what the person can pick, if the status is ASKED
 */
public record Reply(UUID question, String runId, Status status, String text, boolean needsDates, List<Option> options,
                    Optional<SavedResult> result) {

    public enum Status {
        ANSWERED, ASKED, DECLINED,
        /** The model couldn't write a query that holds, or the query took too long. */
        STOPPED,
        /** The run used up its budget or its model calls: that says nothing about the question. */
        OUT_OF_BUDGET
    }
}
