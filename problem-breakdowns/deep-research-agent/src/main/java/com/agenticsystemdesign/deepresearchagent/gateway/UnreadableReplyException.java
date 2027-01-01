package com.agenticsystemdesign.deepresearchagent.gateway;

/** The model answered, and its reply isn't the form. Nothing of the reply is quoted. */
public class UnreadableReplyException extends RuntimeException {

    public UnreadableReplyException() {
        super("the model's reply isn't the form that it got");
    }
}
