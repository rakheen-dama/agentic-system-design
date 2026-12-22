package com.agenticsystemdesign.a2a.desk.lunch;

import java.util.List;

/**
 * What the customer is told. All of it is written by code; a partner's words appear in it only as quotes.
 *
 * @param reasons what the offer is missing, for NOT_MET
 * @param taskId  the partner's task, or null when we never learned of one
 * @param sends   how often the order was sent
 */
public record LunchAnswer(String runId, Kind kind, String text, List<String> reasons, String taskId, int sends) {

    public enum Kind {
        /** The kitchen has finished, and its offer meets the order. */
        ARRANGED,
        /** The kitchen has finished, with something else than was ordered. */
        NOT_MET,
        /** Nothing can have been started, or the kitchen's own record says so. */
        NOT_ARRANGED,
        /** It may have been arranged. A person has to ask. */
        UNKNOWN
    }
}
