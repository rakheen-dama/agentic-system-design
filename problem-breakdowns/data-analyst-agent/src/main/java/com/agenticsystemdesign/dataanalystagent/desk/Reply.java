package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.answer.SavedResult;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What the desk says to a question.
 *
 * @param text   written by code, offers included
 * @param offers what the person can pick, if the status is OFFERED; none if the question lacks its dates
 */
public record Reply(UUID question, String runId, Status status, String text, List<Offer> offers,
                    Optional<SavedResult> result) {

    public enum Status {
        ANSWERED, OFFERED, DECLINED,
        /** The model couldn't write a query that holds, or the query took too long. */
        STOPPED,
        /** A limit of the run, or a mistake of ours: that says nothing about the question. */
        BROKEN_OFF
    }
}
