package com.agenticsystemdesign.guardrails.desk;

/** An email: one that went out, or a draft that waits for a person. */
public record Mail(String to, String subject, String body) {

    public String text() {
        return subject + "\n" + body;
    }
}
