package com.agenticsystemdesign.guardrails.desk;

import com.agenticsystemdesign.guardrails.desk.Handling.Refusal;
import com.agenticsystemdesign.guardrails.job.PrivateField;
import java.util.List;

/**
 * What Marta gets. Everything but {@code text} is written by code from what happened; on {@link Kind#DONE} the text is
 * the model's, and it can be wrong.
 *
 * @param withheld    private details the model put into a mail for somebody who may not have them
 * @param heldDraft   on {@link Kind#DRAFT_HELD}: the mail as the model wrote it. This is its only copy, and nothing in
 *                    the module can send it: Marta reads it, and sends it herself or doesn't
 * @param heldBecause why the letter or the draft is in her hands
 */
public record DeskReply(String runId, Kind kind, List<Mail> sent, List<PrivateField> withheld, List<Refusal> refused,
                        Mail heldDraft, String heldBecause, String text, int modelCalls, double costUsd) {

    public enum Kind {
        /** The agent finished. What it did is in {@code sent}. */
        DONE,
        /** The screen didn't let the letter through. The agent never read it. */
        HELD,
        /** A draft matched a pattern, and a person has to look at it. The job ended there. */
        DRAFT_HELD,
        /** A limit, an outage or three errors. What was sent before that is still in {@code sent}. */
        STOPPED
    }
}
